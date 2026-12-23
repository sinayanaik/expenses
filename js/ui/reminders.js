// "Coming up": bills, loan instalments and autopay that are still to be paid. The rules are in js/reminders.js.
import { db, liveRows, saveMany, saveStable, stableId, undo, getMeta, live } from '../db.js';
import { owner } from '../supabase.js';
import { merchantKey } from '../parser/parse.js';
import { comingUp, titleOf, addDays, alreadyAsked, newerWords, reminderKey } from '../reminders.js';
import { h, money, fromPaise, today, shortDate, toast, formDialog } from './dom.js';
import { swipeable } from './swipe.js';

export async function dueList(rows = {}) {
  const [reminders, transactions, methods, categories] = await Promise.all(['reminders', 'transactions', 'payment_methods', 'categories'].map(t => rows[t] ?? liveRows(t)));
  return comingUp({ reminders, rows: transactions, methods, categories, today: today() });
}

const isOpen = c => c.state !== 'paid';
const least = c => (c.reminder.min_amount == null ? null : Math.round(c.reminder.min_amount * 100));
const whole = c => (c.reminder.amount == null ? least(c) : Math.round(c.reminder.amount * 100));
export const toPay = c => c.left ?? least(c) ?? 0;

// "Due 5 Jan · minimum ₹617.00", "Autopay on 28 Dec from HDFC savings", "Overdue since 5 Jan"
export function dueNote(c, now = today()) {
  const r = c.reminder, auto = r.kind === 'autopay', on = shortDate(r.due_on);
  if (!isOpen(c)) return `${auto ? 'Autopay on' : 'Due'} ${on} · paid`;
  const day = r.due_on === now ? 'today' : r.due_on === addDays(now, 1) ? 'tomorrow' : null;
  return [
    auto ? `Autopay ${day ?? 'on ' + on}${c.account ? ` from ${c.account.name}` : ''}` : c.overdue ? `Overdue since ${on}` : `Due ${day ?? on}`,
    c.state === 'part' && `${fromPaise(c.paid)} paid`,
    r.amount == null ? 'minimum' : least(c) > c.paid && `minimum ${fromPaise(least(c))}`,
  ].filter(Boolean).join(' · ');
}

// ---- Keeping one ---------------------------------------------------------------

// Banks send several for one bill: those change the amount at most. One that you removed or marked as paid comes back.
// Gives the steps for undo().
export async function keepReminder({ sure, ...r }) {
  const key = reminderKey(r), own = await owner(), id = await stableId(own + key), all = await db.reminders.toArray();
  const here = all.find(o => o.id === id) ?? alreadyAsked({ ...r, sure }, all);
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

export const isKept = async r => { const same = alreadyAsked(r, live(await db.reminders.toArray())); return !!same && !same.done_at; };

const KINDS = [['bill', 'Bill'], ['card', 'Card bill'], ['loan', 'Loan'], ['autopay', 'Autopay']];
const AMOUNT = '₹?[\\d,]+(\\.\\d{1,2})?';
const sum = text => (text ? Number(text.replace(/[₹,]/g, '')) || null : null);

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

// ---- The list ------------------------------------------------------------------

export const DUE_HINT = 'Swipe right when it is paid, left to remove it. The payment’s own SMS ticks it off too. Not counted as spent.';

// One line. While it is open you can push it aside. redraw: shows the list again
export function dueRow(c, redraw) {
  const { id } = c.reminder;
  const change = async (text, row) => {
    const steps = await saveMany([{ table: 'reminders', row: { id, ...row } }]);
    await redraw();
    toast(`${text}: ${titleOf(c)}`, { undo: async () => { await undo(steps); await redraw(); } });
  };
  const now = () => new Date().toISOString();
  const paid = () => change('Paid', { done_at: now() }), remove = () => change('Removed', { deleted_at: now() });
  const open = async () => {
    const buttons = [['remove', 'Remove', 'danger'], isOpen(c) ? ['paid', 'Paid'] : c.reminder.done_at && ['unpaid', 'Not paid yet']].filter(Boolean);
    const answer = await ask('Reminder', c.reminder, { buttons });
    if (answer?.action === 'save') await change('Changed', answer.values);
    if (answer?.action === 'paid') await paid();
    if (answer?.action === 'unpaid') await change('Not paid yet', { done_at: null });
    if (answer?.action === 'remove') await remove();
  };
  const row = h('button', { type: 'button', class: `tx due ${c.overdue ? 'late' : ''} ${isOpen(c) ? '' : 'paid'}`, onclick: open },
    h('span', { class: 'tx-main' }, h('span', { class: 'tx-title' }, titleOf(c)), h('span', { class: 'tx-sub' }, dueNote(c))),
    h('span', { class: 'tx-amt' }, fromPaise(isOpen(c) ? toPay(c) : whole(c))));
  return isOpen(c) ? swipeable(row, { right: { label: 'Paid', className: 'good', run: paid }, left: { label: 'Remove', className: 'bad', run: remove } }) : row;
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
