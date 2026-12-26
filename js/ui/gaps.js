// What is not accounted for on a card bill: how much, what it may be, and what puts it right. The rules are in js/gaps.js and js/cards.js.
// Nothing here changes by itself. Each button is one step that you can take back.
import { liveRows, saveMany, saveRow } from '../db.js';
import { merchantKey } from '../parser/parse.js';
import { ruleFor, CHARGES, REFUNDS, CASHBACK } from '../parser/resolve.js';
import { addDays } from '../reminders.js';
import { isRecent } from '../gaps.js';
import { h, fromPaise, today, shortDate, plural, sumLine, formDialog } from './dom.js';
import { AMOUNT, sum, askBill, savePayment } from './reminders.js';
import { categoryFor } from './commitments.js';
import { step, title, seeBill } from './cards.js';

const plain = p => (p / 100).toFixed(2).replace(/\.00$/, '');
const between = (a, b) => (a === b ? `on ${shortDate(a)}` : `between ${shortDate(a)} and ${shortDate(b)}`);
const nameOf = t => `${t.merchant || 'No name'}, ${shortDate(t.occurred_on)}`;
const fresh = t => [{ table: 'transactions', id: t.id, before: null }];

// ---- What you can do about it ---------------------------------------------------------

const change = (table, id, row) => saveMany([{ table, row: { id, ...row } }]);
const addEntry = async row => fresh(await saveRow('transactions', { source: 'manual', ...row }));

// Saves what is left as what the card costs you
async function saveCharges(b, amount) {
  const merchant = 'Interest and fees';
  return addEntry({ amount: amount / 100, occurred_on: b.made, merchant, merchant_key: merchantKey(merchant), payment_method_id: b.account.id, category_id: (await categoryFor(CHARGES, 'expense')).id });
}
// Money that came back for `t`
async function saveRefund(b, t, day = b.made) {
  return addEntry({ amount: t.amount, direction: 'credit', occurred_on: day, merchant: t.merchant, merchant_key: t.merchant_key, payment_method_id: b.account.id, category_id: t.category_id ?? (await categoryFor(REFUNDS, 'income')).id });
}

// Something that no message told of. from, to: the days that it can be from
export async function askMissing(card, { amount, day, from, to }) {
  const [categories, rules] = await Promise.all(['categories', 'merchant_rules'].map(liveRows));
  const v = await formDialog(`Missing on ${card.name}`, [
    { name: 'amount', label: 'Amount (₹)', inputmode: 'decimal', pattern: AMOUNT, required: true, note: 'Only a part of it? Then add the others after this one.' },
    { name: 'merchant', label: 'Where', placeholder: 'Netflix' },
    { name: 'day', label: 'When', type: 'date', required: true, max: to },
    { name: 'category', label: 'Category', type: 'select', options: [['', 'As before for this name'], ...categories.filter(c => c.kind === 'expense').sort((a, b) => a.sort_order - b.sort_order).map(c => [c.id, c.name])] },
  ], { amount: plain(amount), day }, { check: v => (!sum(v.amount) ? 'Enter the amount' : v.day < from ? `This bill begins on ${shortDate(from)}` : null) });
  if (!v) return null;
  const merchant = v.merchant || null, key = merchantKey(merchant), rule = key && ruleFor({ merchantKey: key, direction: 'debit' }, rules, categories);
  return addEntry({ amount: sum(v.amount), occurred_on: v.day, merchant, merchant_key: key, payment_method_id: card.id, category_id: v.category || (rule?.category_id ?? null) });
}

// The other way round: what came back, or was paid
async function askReturned(b, { amount, day = b.made }) {
  const v = await formDialog(`Missing on ${b.account.name}`, [
    { name: 'kind', label: 'What it was', type: 'select', options: [['refund', 'Refund'], ['cashback', 'Cashback'], ['payment', 'Payment of the card']] },
    { name: 'amount', label: 'Amount (₹)', inputmode: 'decimal', pattern: AMOUNT, required: true },
    { name: 'merchant', label: 'From', placeholder: 'Myntra', show: v => v.kind !== 'payment' },
    { name: 'day', label: 'When', type: 'date', required: true, max: b.made },
  ], { kind: 'refund', amount: plain(amount), day }, { check: v => (!sum(v.amount) ? 'Enter the amount' : v.day < b.gap.from ? `This bill begins on ${shortDate(b.gap.from)}` : null) });
  if (!v) return null;
  if (v.kind === 'payment') return savePayment(b.account, { amount: sum(v.amount), day: v.day });
  const merchant = v.merchant || null;
  return addEntry({ amount: sum(v.amount), direction: 'credit', occurred_on: v.day, merchant, merchant_key: merchantKey(merchant), payment_method_id: b.account.id, category_id: (await categoryFor(v.kind === 'refund' ? REFUNDS : CASHBACK, 'income')).id });
}

const leave = (bills, yes = true) => saveMany(bills.map(b => ({ table: 'reminders', row: { id: b.reminder.id, gap_ok: yes ? b.gap.paise / 100 : null } })));

// ---- What it may be --------------------------------------------------------------------

const WHY = { late: 'The bill before was paid late.', part: 'The bill before was not paid in full.', emi: 'Tax on the interest of what is on EMI.' };

// { label, note, button, run }, where run gives the steps for undo()
function says(r, b, c, methods) {
  const { t } = r, on = t && (methods.find(m => m.id === t.payment_method_id)?.name ?? null), more = r.paise > 0, last = r.to > b.made ? b.made : r.to;
  const other = c.shares.length ? ` It can also be from ${c.shares.map(m => m.name).join(' or ')}, which has the same limit.` : '';
  const here = { button: 'Move here', done: `Moved to ${b.account.name}`, run: () => change('transactions', t.id, { payment_method_id: b.account.id }) };
  switch (r.type) {
    case 'waiting': return { label: plural(r.count, 'payment', 'payments'), note: 'Not saved yet.' };
    case 'deleted': return { label: nameOf(t), note: 'You deleted it.', button: 'Bring back', done: 'It is back', run: () => change('transactions', t.id, { deleted_at: null }) };
    case 'elsewhere': return { label: more ? nameOf(t) : `Paid on ${shortDate(t.occurred_on)}`, note: on ? `Is on ${on}. Was it with this card?` : 'Has no account. Was it with this card?', ...here };
    case 'nowhere': return { label: nameOf(t), note: 'Has no account. Was it with this card?', ...here };
    case 'limit': return more
      ? { label: `Spent ${between(r.from, r.to)}`, note: `The limit went down by this, and no entry says why.${other}`, button: 'Add', done: 'Entry added', run: () => askMissing(b.account, { amount: r.paise, day: last, from: b.gap.from, to: b.made }) }
      : { label: `Came back ${between(r.from, r.to)}`, note: `The limit went up by this, and no entry says why.${other}`, button: 'Add', done: 'Entry added', run: () => askReturned(b, { amount: -r.paise, day: last }) };
    case 'charges': return { label: 'Interest, fees and tax', note: `${WHY[r.why]} Your statement has the exact sums.`, button: 'Save as fees', done: 'Saved as fees and interest', run: () => saveCharges(b, r.paise) };
    case 'twice': return { label: nameOf(t), note: `Is here twice, also on ${shortDate(r.other.occurred_on)}.`, button: 'Delete one', done: 'Deleted', run: () => change('transactions', t.id, { deleted_at: new Date().toISOString() }) };
    case 'sent': return { label: `Paid on ${shortDate(t.occurred_on)}`, note: `${on ? `From ${on}. ` : ''}Was it for this card?`, button: 'Yes', done: 'Payment saved', run: () => savePayment(b.account, { amount: t.amount, day: t.occurred_on }) };
    case 'refund': return { label: nameOf(t), note: 'Cost exactly this much. Did the money come back?', button: 'Add refund', done: 'Refund added', run: () => saveRefund(b, t) };
  }
}

const reasonRow = ({ label, note, button, done, run }, value) => h('div', { class: 'why' },
  h('span', { class: 'sum-label' }, label, h('small', {}, note)), h('span', { class: 'sum-value' }, value),
  button && h('button', { type: 'button', class: 'mini', onclick: () => step(done, run()) }, button));

// ---- Where it shows -----------------------------------------------------------------------

export const gapWords = p => (p > 0 ? `${fromPaise(p)} not accounted for` : `Your entries have ${fromPaise(-p)} more than the bill`);

// Under a card in the list
export const cardGap = c => (c.missing ? gapWords(c.missing) : c.extra ? gapWords(-c.extra).replace('the bill', 'its bills') : null);

// The line for all cards, or null
export function gapLine(t, see) {
  if (!t.gaps) return null;
  return h('button', { type: 'button', class: 'card gap-line', onclick: see },
    h('span', { class: 'sum-label' }, h('strong', {}, t.missing ? 'Not accounted for' : 'More in the app than on the bills'),
      h('small', {}, [`in ${plural(t.gaps, 'bill', 'bills')}`, t.missing && t.extra && `${fromPaise(t.extra)} more in the app than on the bills`].filter(Boolean).join(' · '))),
    h('strong', { class: 'sum-value' }, fromPaise(t.missing || t.extra)), h('span', { class: 'go', 'aria-hidden': 'true' }, '›'));
}

// On the page of a bill
export function gapSection(b, c, { methods }) {
  const { gap: g, check: k } = b;
  if (!g) return null;
  const more = g.paise > 0, size = Math.abs(g.paise), rest = g.rest || size, there = k.expected / b.total;
  if (g.ok) return h('section', { class: 'card' }, h('h3', { class: 'both' }, more ? 'Not accounted for' : 'More than the bill', h('span', { class: 'muted' }, fromPaise(size))),
    h('p', { class: 'muted' }, 'You left it as it is.'), h('div', { class: 'actions' }, h('button', { onclick: () => step('Counted again', leave([b], false)) }, 'Count it again')));
  const charges = g.reasons.some(r => r.type === 'charges'), known = g.reasons.some(r => r.type !== 'nowhere');
  return h('section', { class: 'card gap' },
    h('h3', { class: 'both' }, more ? 'Not accounted for' : 'More than the bill', h('span', {}, fromPaise(size))),
    more && there >= 0 && b.total > 0 && [h('span', { class: 'bar' }, h('span', { class: 'bar-fill', style: `width:${there * 100}%` })),
      h('p', { class: 'muted' }, `Your entries say ${fromPaise(k.expected)} of ${fromPaise(b.total)}, ${Math.floor(there * 100)}%.`)],
    !more && h('p', { class: 'muted' }, `The bill is ${fromPaise(b.total)}. Your entries say ${fromPaise(k.expected)}.`),
    g.from < k.from && h('p', { class: 'muted' }, `Nobody told how much the bill before was. So it can be from any day since ${shortDate(g.from)}.`),
    g.reasons.length > 0 ? h('h4', {}, 'What it may be') : h('p', { class: 'muted' }, more ? 'No message and no entry says what it is. The statement of your bank lists every purchase and fee.' : 'Is a refund, cashback or payment missing, or a purchase here that is not from this card?'),
    g.reasons.map(r => reasonRow(says(r, b, c, methods), fromPaise(Math.abs(r.paise)))),
    known && more && g.rest > 0 && sumLine({ label: 'Nobody knows', value: fromPaise(g.rest), cls: 'total' }),
    h('div', { class: 'actions' },
      h('button', { onclick: () => step('Left as it is', leave([b])) }, 'Leave it'),
      more && !charges && h('button', { onclick: () => step('Saved as fees and interest', saveCharges(b, rest)) }, `${fromPaise(rest)} is fees`),
      h('button', { class: 'primary', onclick: () => step('Entry added', more ? askMissing(b.account, { amount: rest, day: b.made, from: g.from, to: b.made }) : askReturned(b, { amount: size })) }, more ? 'Add what is missing' : 'Add what came back')));
}

// A bill with nothing before it
export function firstBill(b, c) {
  const { first: f } = b;
  if (!f) return h('p', { class: 'muted' }, 'There is nothing to compare it with yet. The next bill is compared with this one.');
  const rest = b.total - f.paise;
  return [
    sumLine({ label: `Your entries from ${shortDate(f.from)} to ${shortDate(b.made)}`, value: fromPaise(f.paise) }),
    rest > 0 && sumLine({ label: 'From before, or not in the app', value: fromPaise(rest) }),
    h('p', { class: 'muted' }, 'Enter the bill before this one, also when it was ₹0. Then the app can say what is missing.'),
    h('button', { onclick: () => step('Bill saved', askBill(c, null, addDays(f.from, -1))) }, 'Enter the bill before'),
  ];
}
// On the page of a card: what the limit says since its last bill
export const sinceJumps = (c, from) => c.jumps.map(j => reasonRow({ label: `Spent ${between(j.from, j.to)}`,
  note: `The limit went down by this, and no entry says why.${c.shares.length ? ` It can also be from ${c.shares.map(m => m.name).join(' or ')}, which has the same limit.` : ''}`,
  button: 'Add', done: 'Entry added', run: () => askMissing(c.card, { amount: j.paise, day: j.to, from: j.from < from ? from : j.from, to: today() }) }, fromPaise(j.paise)));

// Every bill that is off, the newest first
export function gapPage({ cards }) {
  const off = cards.filter(c => !c.card.archived).flatMap(c => c.bills.filter(b => b.gap && isRecent(b.made, today())).map(b => ({ b, c }))).sort((x, y) => (x.b.made < y.b.made ? 1 : x.b.made > y.b.made ? -1 : x.c.card.name.localeCompare(y.c.card.name)));
  const [open, left] = [false, true].map(ok => off.filter(x => x.b.gap.ok === ok));
  const row = ({ b, c }) => sumLine({ label: c.card.name, note: [`Bill of ${shortDate(b.made)}`, !b.gap.ok && b.gap.reasons.length > 0 && `${plural(b.gap.reasons.length, 'hint', 'hints')}`, b.gap.paise < 0 && 'more in the app than on the bill'].filter(Boolean).join(' · '),
    value: fromPaise(Math.abs(b.gap.paise)), cls: b.gap.paise < 0 ? 'came' : '', see: () => seeBill(b) });
  return [
    title('Not accounted for', 'Back to everything you owe'),
    h('section', { class: 'card' },
      h('p', { class: 'muted' }, 'What the bills of the last 12 months say, and your entries do not. It is not counted as spent until you add it.'),
      open.length ? open.map(row) : h('p', {}, 'Every bill adds up.'),
      open.length > 1 && h('div', { class: 'actions' }, h('button', { onclick: () => step('Left as they are', leave(open.map(x => x.b))) }, 'Leave all as they are'))),
    left.length > 0 && h('details', { class: 'card accounts' }, h('summary', {}, `${left.length} left as they are`), left.map(row)),
  ];
}
