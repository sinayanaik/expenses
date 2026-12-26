// "Coming up": bills, loan instalments and autopay that are still to be paid. The rules are in js/reminders.js and js/cards.js.
// Here is also what you can do with a card bill: enter it, say that it is paid, remove it.
import { db, liveRows, saveMany, saveRow, saveStable, stableId, undo, getMeta, live } from '../db.js';
import { owner } from '../supabase.js';
import { merchantKey } from '../parser/parse.js';
import { titleOf, addDays, daysBetween, alreadyAsked, newerWords, reminderKey } from '../reminders.js';
import { cardsOf, dueAfter } from '../cards.js';
import { takenBack } from '../gaps.js';
import { hasRole, CARD_BILL } from '../parser/resolve.js';
import { h, money, fromPaise, today, shortDate, plural, toast, formDialog } from './dom.js';
import { swipeable } from './swipe.js';
import { seeBill, seeCommitment } from './cards.js';
import { payOldest, skipMonth } from './commitments.js';

// All bills, cards and commitments, worked out in one go: { due, cards, commitments, totals } and the rows they come from. rows: what you have read already
export async function cardData(rows = {}) {
  const [transactions, methods, categories, commitments, reminders, deleted] = await Promise.all([...['transactions', 'payment_methods', 'categories', 'commitments'].map(t => rows[t] ?? liveRows(t)),
    db.reminders.toArray(), db.transactions.filter(t => !!t.deleted_at && !takenBack(t)).toArray()]);                     // also removed ones
  return { methods, categories, rows: transactions, ...cardsOf({ reminders, rows: transactions, methods, categories, commitments, deleted, today: today() }) };
}
export const dueList = async rows => (await cardData(rows)).due;

export const isOpen = c => c.state !== 'paid';
const least = c => (c.reminder.min_amount == null ? null : Math.round(c.reminder.min_amount * 100));
const whole = c => (c.reminder.amount == null ? least(c) : Math.round(c.reminder.amount * 100));
export const toPay = c => c.left ?? least(c) ?? 0;

// "Due 5 Jan · minimum ₹617.00", "Autopay on 28 Dec from HDFC savings", "Overdue since 5 Jan"
export function dueNote(c, now = today()) {
  const r = c.reminder, auto = r.kind === 'autopay', on = shortDate(r.due_on);
  if (!isOpen(c)) return `${auto ? 'Autopay on' : 'Due'} ${on} · paid`;
  if (c.interest) return `Was due ${on} · minimum paid, interest runs on the rest`;
  const day = r.due_on === now ? 'today' : r.due_on === addDays(now, 1) ? 'tomorrow' : null;
  return [
    r.kind === 'borrowed' && 'Borrowed',
    auto ? `Autopay ${day ?? 'on ' + on}${c.account ? ` from ${c.account.name}` : ''}` : c.overdue ? `Overdue since ${on}` : `Due ${day ?? on}`,
    c.state === 'part' && `${fromPaise(c.paid)} paid`,
    r.amount == null ? (least(c) == null ? 'amount not known' : 'minimum') : least(c) > c.paid && `minimum ${fromPaise(least(c))}`,
    c.estimated && r.amount != null && 'estimated',
  ].filter(Boolean).join(' · ');
}

// Where a card bill stands: "Due 25 Dec, in 3 days", "Paid on 21 Dec", "Overdue since 5 Dec". past: a later bill has come, with what was left of this one
export function billState(b, past = false, now = today()) {
  if (b.total != null && b.total <= 0) return 'Nothing to pay';
  const est = b.estimated && b.total != null ? ' · estimated' : '';
  if (!isOpen(b)) return `Paid${b.paidOn ? ` on ${shortDate(b.paidOn)}` : ''}${b.late ? `, ${plural(daysBetween(b.due, b.paidOn), 'day', 'days')} late` : ''}${est}`;
  if (past) return (b.total == null ? 'Amount not known' : b.paid ? `${fromPaise(b.paid)} of it paid, the rest came with the next bill` : 'No payment found') + est;
  if (b.interest) return `Minimum paid. Interest runs on the rest since ${shortDate(b.due)}`;
  if (!b.due) return `Enter when it is due${est}`;
  const days = daysBetween(now, b.due), on = shortDate(b.due);
  return (b.overdue ? `Overdue since ${on}` : days < 0 ? `Was due ${on}` : `Due ${on}, ${days === 0 ? 'today' : days === 1 ? 'tomorrow' : `in ${days} days`}`) + (b.state === 'part' ? ` · ${fromPaise(b.paid)} paid` : '') + est;
}

// "Paid too much" on a card is money you have there, which a minus sign alone does not say
export const owed = p => p < 0 ? `${fromPaise(-p)} in your favour` : fromPaise(p);

// How much of the limit is used. c: { limit, left }, in paise
export function limitBar({ limit, left }) {
  if (left == null) return null;
  const used = limit > 0 ? Math.min(100, Math.max(0, ((limit - left) / limit) * 100)) : 0;
  return h('span', { class: 'limit' },
    h('span', { class: 'bar' }, h('span', { class: `bar-fill ${used >= 80 ? 'high' : ''}`, style: `width:${used}%` })),
    h('small', {}, left < 0 ? `${fromPaise(-left)} over the limit of ${fromPaise(limit)}` : `${fromPaise(left)} left of ${fromPaise(limit)}`));
}

// ---- Keeping one ---------------------------------------------------------------

// Banks send several for one bill: those change the amount at most. One that you removed or marked as paid comes back.
// Gives the steps for undo().
export async function keepReminder({ sure, ...r }) {
  const key = reminderKey(r), own = await owner(), id = await stableId(own + key), all = await db.reminders.toArray();
  const here = all.find(o => o.id === id) ?? alreadyAsked({ ...r, sure }, all, await liveRows('payment_methods'));
  const keep = row => getMeta('keepRawSms', true).then(yes => (yes ? row : { ...row, raw_sms: null }));
  if (!here) {
    const row = await saveStable('reminders', own, key, await keep(r));
    return [{ table: 'reminders', id: row.id, before: null }];
  }
  const back = here.deleted_at || here.done_at ? { deleted_at: null, done_at: null } : {};
  const words = newerWords({ ...here, ...back }, { ...r, sure });
  const change = { ...back, ...(words && await keep(words)) };
  return Object.keys(change).length ? saveMany([{ table: 'reminders', row: { id: here.id, ...change } }]) : [];
}

export const isKept = async r => { const same = alreadyAsked(r, live(await db.reminders.toArray()), await liveRows('payment_methods')); return !!same && !same.done_at; };

const KINDS = [['bill', 'Bill'], ['card', 'Card bill'], ['loan', 'Loan'], ['autopay', 'Autopay']];
export const AMOUNT = '₹?[\\d,]+(\\.\\d{1,2})?';
export const sum = text => (text ? Number(text.replace(/[₹,]/g, '')) || null : null);

// Opens the form. Gives { action: 'save', values } or the other button you chose, or null.
async function ask(title, r, { isNew = false, buttons = [] } = {}) {
  const v = await formDialog(title, [
    isNew && { name: 'kind', label: 'What it is', type: 'select', options: KINDS },
    { name: 'payee', label: 'Who or what', placeholder: 'Airtel' },
    { name: 'amount', label: 'Amount (₹)', inputmode: 'decimal', pattern: AMOUNT, required: r.min_amount == null },
    { name: 'min_amount', label: 'Minimum (₹)', inputmode: 'decimal', pattern: AMOUNT, show: v => (v.kind ?? r.kind) === 'card' },
    { name: 'due_on', label: r.kind === 'autopay' ? 'Taken on' : 'Due on', type: 'date', required: true },
  ].filter(Boolean), r, { more: r.raw_sms && h('details', { class: 'sms' }, h('summary', {}, 'Original SMS'), h('p', {}, r.raw_sms)), buttons });
  if (!v || v.action) return v;
  const kind = v.kind ?? r.kind, payee = v.payee || null;
  return { action: 'save', values: { kind, payee, amount: sum(v.amount), min_amount: kind === 'card' ? sum(v.min_amount) : null, due_on: v.due_on,
    payee_key: kind === 'card' ? null : payee === r.payee ? r.payee_key : merchantKey(payee) } };
}

// For a message that you say is one. Gives the reminder to keep, or null.
export async function askReminder(r) {
  const answer = await ask('New reminder', r, { isNew: true });
  return answer && { ...r, ...answer.values };
}

// ---- A card bill ------------------------------------------------------------------

// A row that is new: taking it back must leave nothing that stands for a bill
export const newBill = async row => {
  const saved = await saveRow('reminders', row);
  return [{ table: 'reminders', id: saved.id, before: { ...saved, due_on: '1970-01-01', billed_on: null, deleted_at: new Date().toISOString() } }];
};
const typedBill = (card, more) => ({ kind: 'card', payee: card.name, payee_key: null, bank: card.bank ?? null, last4: card.last4 ?? null, payment_method_id: card.id, raw_sms: null, done_at: null, created_at: new Date().toISOString(), deleted_at: null, ...more });

// Enter the bill of a card, or correct `b`. Gives the steps for undo(), or null. c: one of cardsOf().cards. day: when it was made, for an older one
export async function askBill(c, b = null, day = null) {
  const now = today(), here = b ?? (!day && c.bill?.estimated ? c.bill : null);
  const made = day ?? here?.made ?? (c.next && c.next.made <= now ? c.next.made : b ? '' : now);
  const v = await formDialog(b && !b.estimated ? 'Change the bill' : `Bill of ${c.card.name}`, [
    { name: 'amount', label: 'Total due (₹)', inputmode: 'decimal', pattern: AMOUNT, required: true, note: here?.estimated && here.total > 0 ? `Your entries say ${fromPaise(here.total)}.` : null },
    { name: 'min_amount', label: 'Minimum due (₹)', inputmode: 'decimal', pattern: AMOUNT, placeholder: 'Optional' },
    { name: 'billed_on', label: 'Made on', type: 'date', required: true, max: now },
    { name: 'due_on', label: 'Due on', type: 'date', required: true },
  ], { amount: b?.estimated ? null : b?.reminder.amount, min_amount: b?.reminder.min_amount, billed_on: made, due_on: here?.due ?? (made && dueAfter(c.card, made)) }, { check: v => v.due_on < v.billed_on ? 'It is due before it is made' : null });
  if (!v) return null;
  const values = { amount: Number(v.amount.replace(/[₹,]/g, '')), min_amount: sum(v.min_amount), billed_on: v.billed_on, due_on: v.due_on };
  // Its SMS may have come already: then this corrects that one
  const same = b && !b.estimated ? b.reminder : alreadyAsked({ ...typedBill(c.card, values), sure: true }, live(await db.reminders.toArray()), await liveRows('payment_methods'));
  return same ? saveMany([{ table: 'reminders', row: { id: same.id, ...values } }]) : newBill(typedBill(c.card, values));
}

export const markPaid = (b, yes = true) => saveMany([{ table: 'reminders', row: { id: b.reminder.id, done_at: yes ? new Date().toISOString() : null } }]);
export const removeBill = b => b.estimated
  ? newBill(typedBill(b.account, { amount: b.total == null ? null : b.total / 100, min_amount: null, billed_on: b.made, due_on: b.reminder.due_on, deleted_at: new Date().toISOString() }))    // remembered, so that it is not worked out again
  : saveMany([{ table: 'reminders', row: { id: b.reminder.id, deleted_at: new Date().toISOString() } }]);

// A payment on a card, and when you say which account it came from, also there. Gives the steps for undo().
export async function savePayment(card, { amount, day, from = null }) {
  const category = (await liveRows('categories')).find(c => hasRole(c, CARD_BILL)) ?? await saveRow('categories', { name: CARD_BILL, kind: 'transfer', icon: CARD_BILL, sort_order: 99 });
  const row = { amount, occurred_on: day, category_id: category.id, notes: null, tags: [], source: 'manual', raw_sms: null, ref_no: null, fingerprint: null, deleted_at: null };
  const saved = [await saveRow('transactions', { ...row, direction: 'credit', merchant: null, merchant_key: null, payment_method_id: card.id })];
  if (from) saved.push(await saveRow('transactions', { ...row, direction: 'debit', merchant: card.name, merchant_key: merchantKey(card.name), payment_method_id: from }));
  return saved.map(t => ({ table: 'transactions', id: t.id, before: null }));
}

// The same with a form: how much, when, and from where. c: one of cardsOf().cards
export async function askPayment(c) {
  const accounts = (await liveRows('payment_methods')).filter(m => !m.archived && m.type === 'bank_account'), left = c.bill && isOpen(c.bill) ? c.bill.left ?? least(c.bill) : null;
  const v = await formDialog(`Payment on ${c.card.name}`, [
    { name: 'amount', label: 'Amount (₹)', inputmode: 'decimal', pattern: AMOUNT, required: true },
    { name: 'day', label: 'Paid on', type: 'date', required: true, max: today() },
    accounts.length > 0 && { name: 'from', label: 'Also take it off', type: 'select', options: [['', 'No account'], ...accounts.map(a => [a.id, a.name])], note: 'Choose one only when its own SMS is not in the app.' },
  ].filter(Boolean), { amount: left > 0 ? (left / 100).toFixed(2).replace(/\.00$/, '') : null, day: today() }, { check: v => sum(v.amount) ? null : 'Enter the amount' });
  return v && savePayment(c.card, { amount: sum(v.amount), day: v.day, from: v.from || null });
}

// ---- The list ------------------------------------------------------------------

export const DUE_HINT = 'Swipe right when it is paid, left to remove or skip it. The payment’s own SMS ticks it off too. Not counted as spent.';

// One line. While it is open you can push it aside. redraw: shows the list again
export function dueRow(c, redraw) {
  const { id } = c.reminder;
  const change = async (text, row) => {
    const steps = await saveMany([{ table: 'reminders', row: { id, ...row } }]);
    await redraw();
    toast(`${text}: ${titleOf(c)}`, { undo: async () => { await undo(steps); await redraw(); } });
  };
  const now = () => new Date().toISOString();
  // On a card that is in the app this is a payment like any other: it also lowers what you owe
  const done = async (text, steps) => {
    if (!steps) return false;                // for swipeable(): the line stays
    await redraw();
    toast(`${text}: ${titleOf(c)}`, { undo: async () => { await undo(steps); await redraw(); } });
  };
  // Money that you promised is paid with an entry too, for the oldest month that is open
  const payNow = async () => { const p = await payOldest(c); if (!p) return false; await done(`Paid for ${shortDate(p.due.due)}`, p.steps); };
  const paid = async () => c.commitment ? payNow() : c.card ? done('Paid', c.left > 0 ? await savePayment(c.account, { amount: c.left / 100, day: today() }) : await askPayment({ card: c.account, bill: c })) : change('Paid', { done_at: now() });
  const remove = async () => c.card ? done('Removed', await removeBill(c)) : change('Removed', { deleted_at: now() });
  const open = async () => {
    if (c.commitment) return seeCommitment(c.commitment.id);
    if (c.card) return seeBill(c);
    const buttons = [['remove', 'Remove', 'danger'], isOpen(c) ? ['paid', 'Paid'] : c.reminder.done_at && ['unpaid', 'Not paid yet']].filter(Boolean);
    const answer = await ask('Reminder', c.reminder, { buttons });
    if (answer?.action === 'save') await change('Changed', answer.values);
    if (answer?.action === 'paid') await paid();
    if (answer?.action === 'unpaid') await change('Not paid yet', { done_at: null });
    if (answer?.action === 'remove') await remove();
  };
  const row = h('button', { type: 'button', class: `tx due ${c.overdue ? 'late' : ''} ${isOpen(c) ? '' : 'paid'}`, onclick: open },
    h('span', { class: 'tx-main' }, h('span', { class: 'tx-title' }, titleOf(c)), h('span', { class: 'tx-sub' }, dueNote(c))),
    h('span', { class: 'tx-amt' }, isOpen(c) && whole(c) == null ? 'Enter bill' : fromPaise(isOpen(c) ? toPay(c) : whole(c))));
  if (!isOpen(c)) return row;
  // A month of rent can be skipped, but a loan or what you borrowed does not go away
  const left = !c.commitment ? { label: 'Remove', className: 'bad', run: remove } : c.commitment.kind === 'fixed' ? { label: 'Skip', className: 'bad', run: async () => done('Skipped', await skipMonth(c)) } : null;
  return swipeable(row, { right: { label: 'Paid', className: 'good', run: paid }, left });
}

// max: how many before "See all". Without it, also what is paid.
export function dueSection(list, redraw, { max, onAll } = {}) {
  const open = list.filter(isOpen), paid = list.filter(c => !isOpen(c)).reverse();
  if (!(max ? open : list).length) return null;
  return h('section', { class: 'day coming' },
    h('div', { class: 'day-head' }, h('span', {}, 'Coming up'), h('span', {}, open.length ? `${fromPaise(open.reduce((s, c) => s + toPay(c), 0))} to pay` : 'Everything is paid')),
    open.slice(0, max).map(c => dueRow(c, redraw)),
    max && open.length > max && h('button', { type: 'button', class: 'mini', onclick: onAll }, `See all ${open.length}`),
    !max && open.length > 0 && h('p', { class: 'muted hint' }, DUE_HINT),
    !max && paid.length > 0 && h('details', { open: remembered.open, ontoggle: e => { remembered.open = e.target.open; } }, h('summary', {}, `${paid.length} paid`), paid.map(c => dueRow(c, redraw))));
}
const remembered = { open: false };          // stays as you left it while the list is drawn again

// ---- One that was pasted ---------------------------------------------------------

// What the card on the Add screen says about it
export function reminderText(r) {
  const c = { reminder: r, account: null, state: 'open', paid: 0, overdue: r.due_on < today() && r.kind !== 'autopay' };
  return { title: `${titleOf(c)} · ${money(r.amount ?? r.min_amount)}`, note: dueNote(c) };
}
