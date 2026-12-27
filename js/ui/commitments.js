// Rent, loans, purchases on EMI and money borrowed or lent, on the Credit screen: a line and a page for each, its form, and what you can do with it.
// Which months are paid, and what still counts, is worked out in js/commitments.js.
import { db, liveRows, saveMany, saveRow, saveStable } from '../db.js';
import { owner } from '../supabase.js';
import { KINDS, isPersonal, isRegular, inMonth, goesOn, countsFrom, soonFrom } from '../commitments.js';
import { paise, accountOf } from '../accounts.js';
import { daysBetween, addDays } from '../reminders.js';
import { merchantKey } from '../parser/parse.js';
import { hasRole, LENDING } from '../parser/resolve.js';
import { h, money, fromPaise, today, shortDate, plural, sumLine, formDialog } from './dom.js';
import { cardData, billState, isOpen, newBill, AMOUNT, sum } from './reminders.js';
import { editMethod } from './pickers.js';
import { openEditor } from './add.js';
import { title, step, seeCard } from './cards.js';

const now = () => new Date().toISOString();
const localDay = iso => new Date(iso).toLocaleDateString('en-CA');
const plain = p => (p / 100).toFixed(2).replace(/\.00$/, '');            // paise as you would type it
const often = n => (n === 1 ? 'every month' : n === 12 ? 'every year' : `every ${n} months`);
const nth = n => n + (n % 10 === 1 && n !== 11 ? 'st' : n % 10 === 2 && n !== 12 ? 'nd' : n % 10 === 3 && n !== 13 ? 'rd' : 'th');

// ---- What it says -----------------------------------------------------------------

const ended = c => ({ fixed: 'It has ended', loan: 'Paid off', card_emi: 'All of it is in your bills' })[c.kind] ?? 'Settled';

// Where it stands: "Due 5 Jan, in 3 days", "Paid. The next one is due 5 Feb", "9 of 12 instalments are still to come"
export function standing(s, now = today()) {
  const { commitment: c, due, next } = s;
  if (s.finished) return c.done_at && !isRegular(c) ? `Settled on ${shortDate(localDay(c.done_at))}` : ended(c);
  if (c.kind === 'card_emi') return `${s.timesLeft}${c.times_all ? ` of ${c.times_all}` : ''} still to come, the next one with the bill of ${shortDate(next)}`;
  if (isPersonal(c)) { const b = s.dues[0]; return b.due ? billState(b, false, now) : [c.made_on && `Since ${shortDate(c.made_on)}`, b.paid > 0 && `${fromPaise(b.paid)} paid back`].filter(Boolean).join(' · ') || 'No day is set'; }
  const more = s.dues.filter(isOpen).length;
  if (due) return billState(due, false, now) + (more > 1 ? ` · ${more} are open` : '');
  return `${s.dues.some(b => b.payments.length || b.reminder.done_at) ? 'Paid. The next' : 'The first'} one is due ${shortDate(next.due)}`;
}

// What is to be paid now or else next, or for one that ends all that is left
const amountOf = s => (!isRegular(s.commitment) ? s.left : s.due ? s.dues.reduce((sum, b) => sum + b.left, 0) : s.next?.left ?? 0);

export function commitmentLine(s, open) {
  const { commitment: c } = s, amount = amountOf(s);
  return h('button', { type: 'button', class: 'account', onclick: open },
    h('span', { class: 'tx-main' },
      h('span', { class: 'tx-title' }, c.name),
      h('span', { class: `tx-sub ${s.overdue ? 'error' : ''}` }, standing(s)),
      c.kind === 'loan' && !s.finished && s.timesLeft != null && h('span', { class: 'tx-sub' }, `${plural(s.timesLeft, 'instalment', 'instalments')} left, ${fromPaise(s.left)} in all`)),
    h('span', { class: `tx-amt ${s.overdue ? 'error' : ''}` }, amount ? fromPaise(amount) : ''));
}

// ---- One of them --------------------------------------------------------------------

export function commitmentPage(s, { methods, categories }) {
  const { commitment: c } = s, account = methods.find(m => m.id === c.payment_method_id)?.name, person = isPersonal(c), regular = isRegular(c);
  const facts = person ? [c.made_on && `Since ${shortDate(c.made_on)}.`]
    : c.kind === 'card_emi' ? [`${money(c.amount)} in each bill of ${account ?? 'a card that is gone'}.`, c.price && `The price was ${money(c.price)}.`]
    : [`${money(c.amount)} ${often(c.every)}${c.due_day ? ` on the ${nth(c.due_day)}` : ''}.`, (c.payee || account) && `Paid${c.payee ? ` to ${c.payee}` : ''}${account ? ` from ${account}` : ''}.`,
       c.kind === 'loan' && (s.timesLeft == null ? 'Say under Edit how many are left. Then all of it counts in what you owe.' : c.times_all && `${s.timesLeft} of ${c.times_all} instalments are left.`)];
  const months = [...s.dues, ...(s.next?.reminder ? [s.next] : [])].reverse();
  const change = text => ({ onclick: () => step(text, saveMany([{ table: 'commitments', row: { id: c.id, done_at: c.done_at ? null : now() } }])) });
  return [
    title(c.name, 'Back to everything you owe', h('button', { onclick: () => step('Changed', askCommitment(c.kind, { s })) }, 'Edit')),
    h('section', { class: 'card' },
      h('p', { class: 'muted' }, KINDS[c.kind].label),
      h('p', { class: 'big' }, h('span', { class: 'tile-label' }, c.kind === 'lent' ? 'Still to come back' : c.kind === 'card_emi' ? 'Still to come into your bills' : 'You owe'), h('strong', {}, fromPaise(s.counts))),
      h('p', { class: s.overdue ? 'error' : '' }, h('strong', {}, standing(s))),
      h('p', { class: 'muted' }, facts.filter(Boolean).join(' ')),
      c.kind === 'card_emi' && account && h('button', { onclick: () => seeCard(c.payment_method_id) }, 'See the card'),
      c.kind !== 'card_emi' && !c.done_at && h('div', { class: 'actions' },
        person && h('button', { onclick: () => step('Saved', askMore(s)) }, c.kind === 'lent' ? 'Lent more' : 'Borrowed more'),
        !s.finished && h('button', { class: 'primary', onclick: () => step('Payment saved', askPaid(s)) }, c.kind === 'lent' ? 'Money came back' : 'Record payment'))),
    regular && months.length > 0 && h('section', { class: 'card' },
      h('h3', {}, 'Every payment that was due'),
      months.map(b => sumLine({ label: `Due ${shortDate(b.due)}`, note: b.now || !isOpen(b) || b.paid ? billState(b) : `In Due now from ${shortDate(soonFrom(b.due))}`, value: fromPaise(b.total), cls: b.overdue ? 'late' : '', see: () => step('Changed', askMonth(b)) })),
      h('p', { class: 'muted' }, `Tap one to change its amount or day, ${c.kind === 'fixed' ? 'to skip it, ' : ''}or to say that it is paid without an entry.`)),
    s.payments.length > 0 && h('section', { class: 'card' },
      h('h3', {}, c.kind === 'card_emi' ? 'The purchase' : person ? 'What went back and forth' : 'Entries that you put here'),
      [...s.payments].reverse().map(t => sumLine({ label: t.merchant || categories.find(x => x.id === t.category_id)?.name || 'Entry', note: shortDate(t.occurred_on), value: (t.direction === 'credit' ? '+' : person ? '−' : '') + money(t.amount), cls: t.direction === 'credit' ? 'came' : '', see: () => openEditor(t) }))),
    h('div', { class: 'actions' },
      h('button', { class: 'danger', onclick: () => step(`Removed ${c.name}`, saveMany([{ table: 'commitments', row: { id: c.id, deleted_at: now() } }])) }, 'Remove'),
      c.done_at ? h('button', change('Open again'), 'Open again') : !s.finished && h('button', change({ fixed: 'It has ended', loan: 'Paid off' }[c.kind] ?? 'Settled'), { fixed: 'It has ended', loan: 'Paid off', card_emi: 'Settled early' }[c.kind] ?? 'Settled')),
    h('p', { class: 'muted hint' }, 'Its entries stay when you remove it.'),
  ];
}

// ---- Entries for it --------------------------------------------------------------------

// A category that is there only once you need it
export async function categoryFor(role, kind) {
  const there = (await liveRows('categories')).find(c => hasRole(c, role));
  return there ?? saveStable('categories', await owner(), `:cat:${role}`, { name: role, kind, icon: role, sort_order: 99, deleted_at: null });
}
// The one of what you borrow and lend: neither spent nor received
export const lendingCategory = () => categoryFor(LENDING, 'transfer');

// direction: when it is not the usual one, as for more that you borrow
async function saveEntry(c, { amount, day, method, direction = c.kind === 'lent' ? 'credit' : 'debit' }) {
  const merchant = c.payee || c.name;
  const row = await saveRow('transactions', { amount, direction, occurred_on: day, merchant, merchant_key: c.payee ? c.payee_key : merchantKey(c.name), payment_method_id: method || null,
    category_id: isPersonal(c) ? (await lendingCategory()).id : c.category_id, commitment_id: c.id, source: 'manual' });
  return [{ table: 'transactions', id: row.id, before: null }];
}

// The oldest month that is open, paid today. Gives { steps, due }, or null
export async function payOldest(b) {
  const s = (await cardData()).commitments.find(s => s.commitment.id === b.commitment.id);
  if (!s?.due) return null;
  return { due: s.due, steps: await saveEntry(s.commitment, { amount: s.due.left / 100, day: today(), method: s.commitment.payment_method_id }) };
}

const canPay = async () => (await liveRows('payment_methods')).filter(m => !m.archived);
const hasMoney = m => ['bank_account', 'wallet', 'cash'].includes(m.type);
const ONLY_IF = 'Choose one only when its own SMS is not in the app.';

async function askPaid(s) {
  const { commitment: c } = s, person = isPersonal(c), accounts = (await canPay()).filter(m => !person || hasMoney(m)), b = s.due ?? s.next;
  const v = await formDialog(c.kind === 'lent' ? `${c.name} paid back` : `Payment for ${c.name}`, [
    { name: 'amount', label: 'Amount (₹)', inputmode: 'decimal', pattern: AMOUNT, required: true, note: person ? null : 'Is its SMS in the app? Then open that entry and choose this under Part of.' },
    { name: 'day', label: 'Paid on', type: 'date', required: true, max: today() },
    { name: 'method', label: !person ? 'Paid from' : c.kind === 'lent' ? 'Also put it in' : 'Also take it off', type: 'select', options: [['', person ? 'No account' : 'Not set'], ...accounts.map(m => [m.id, m.name])], note: person ? ONLY_IF : null },
  ], { amount: plain(b?.left || s.left || paise(c.amount)), day: today(), method: person ? '' : c.payment_method_id }, { check: v => sum(v.amount) ? null : 'Enter the amount' });
  return v && saveEntry(c, { amount: sum(v.amount), day: v.day, method: v.method });
}

async function askMore(s) {
  const { commitment: c } = s, lent = c.kind === 'lent', accounts = (await canPay()).filter(hasMoney);
  const v = await formDialog(lent ? `Lent ${c.name} more` : `Borrowed more from ${c.name}`, [
    { name: 'amount', label: 'Amount (₹)', inputmode: 'decimal', pattern: AMOUNT, required: true },
    { name: 'day', label: 'When', type: 'date', required: true, max: today() },
    { name: 'method', label: lent ? 'Also take it off' : 'Also put it in', type: 'select', options: [['', 'No account'], ...accounts.map(m => [m.id, m.name])], note: ONLY_IF },
  ], { day: today() }, { check: v => sum(v.amount) ? null : 'Enter the amount' });
  return v && saveEntry(c, { amount: sum(v.amount), day: v.day, method: v.method, direction: lent ? 'debit' : 'credit' });
}

// ---- One month of it ---------------------------------------------------------------------

// A month is only kept when something about it is different
const month = (b, more) => b.stored ? saveMany([{ table: 'reminders', row: { id: b.reminder.id, ...more } }])
  : newBill({ kind: b.reminder.kind, payee: b.commitment.name, payee_key: b.commitment.payee_key, amount: b.total / 100, due_on: b.due, commitment_id: b.commitment.id, created_at: now(), ...more });
export const skipMonth = b => month(b, { deleted_at: now() });

async function askMonth(b) {
  const { commitment: c, reminder: r } = b, open = isOpen(b);
  const v = await formDialog(`${c.name}, due ${shortDate(b.due)}`, [
    { name: 'amount', label: 'Amount this time (₹)', inputmode: 'decimal', pattern: AMOUNT, required: true },
    { name: 'due_on', label: 'Due on', type: 'date', required: true },
  ], { amount: plain(b.total), due_on: b.due }, {
    check: v => !sum(v.amount) ? 'Enter the amount' : Math.abs(daysBetween(b.day, v.due_on)) > 15 ? 'That is another month. Change the day of all of them under Edit.' : null,
    more: r.raw_sms && h('details', { class: 'sms' }, h('summary', {}, 'Original SMS'), h('p', {}, r.raw_sms)),
    buttons: [open && c.kind === 'fixed' && ['skip', 'Skip it'], open && ['done', 'Paid, no entry'], r.done_at && ['open', 'Not paid yet']].filter(Boolean) });
  if (!v) return null;
  if (v.action) return month(b, { skip: { deleted_at: now() }, done: { done_at: now() }, open: { done_at: null } }[v.action]);
  return month(b, { amount: sum(v.amount), due_on: v.due_on });
}

// ---- Its form ------------------------------------------------------------------------------

const MANY = '[1-9]\\d?|[1-5]\\d\\d|600';
const EVERY = [1, 2, 3, 4, 6, 12].map(n => [String(n), often(n).replace(/^e/, 'E')]);

// Adds one, or changes `s`, one of cardsOf().commitments. entry: the payment that you made it from.
// Gives the steps for undo(), or null when you changed your mind.
export async function askCommitment(kind, { s = null, entry = null } = {}) {
  const c = s?.commitment ?? null, { methods, categories, cards } = await cardData();
  const accounts = methods.filter(m => !m.archived || m.id === c?.payment_method_id), of = list => list.map(x => [x.id, x.name]);
  const amount = { name: 'amount', inputmode: 'decimal', pattern: AMOUNT, required: true }, optional = { placeholder: 'Optional' };
  const save = (row, more = []) => saved(c, row, entry, more);
  const from = entry && { name: entry.merchant ?? '', amount: plain(paise(entry.amount)), payee: entry.merchant ?? '', payment_method_id: entry.payment_method_id, category_id: entry.category_id };

  if (kind === 'card_emi') {
    const list = accounts.filter(m => m.type === 'credit_card' && !m.pay_later), card = entry ? accountOf(methods.find(m => m.id === entry.payment_method_id), methods) : list[0];
    const linked = !!entry || s?.payments.length > 0;
    // The next bill that is made after the purchase has the first one
    const nextBill = (id, day) => { const { bill_day: on } = methods.find(m => m.id === id) ?? {}; return on ? (inMonth(day, on) > day ? inMonth(day, on) : inMonth(day, on, 1)) : ''; };
    const v = await formDialog(c ? `Change ${c.name}` : 'Card purchase on EMI', [
      { name: 'name', label: 'What you bought', required: true, placeholder: 'Phone' },
      { name: 'payment_method_id', label: 'With which card', type: 'select', options: of(list) },
      { ...amount, label: 'In each bill (₹)', note: 'With interest, without the tax on it.' },
      { name: 'times', label: 'In how many bills', inputmode: 'numeric', pattern: MANY, required: true, placeholder: '12', note: 'All of them, also those that you had already.' },
      { name: 'starts_on', label: 'First bill that has one', type: 'date', required: true, note: 'The day on which that bill was or will be made.' },
      { name: 'price', label: 'Price (₹)', inputmode: 'decimal', pattern: AMOUNT, ...optional, note: 'It takes up that much of the card’s limit, and gives some back with each bill.' },
      linked && { name: 'made_on', label: 'Turned into EMI on', type: 'date', required: true, note: 'On that day the price comes off what you owe on the card. From then on each bill has an instalment.' },
    ].filter(Boolean), c ?? { ...from, amount: '', price: from?.amount, payment_method_id: card?.id, starts_on: card && nextBill(card.id, entry?.occurred_on ?? today()), made_on: entry?.occurred_on });
    if (!v) return null;
    return save({ kind, name: v.name, amount: sum(v.amount), price: sum(v.price), payment_method_id: v.payment_method_id || null, times: Number(v.times), times_all: Number(v.times), starts_on: v.starts_on,
      due_day: Number(v.starts_on.slice(8)), made_on: v.made_on || c?.made_on || null, category_id: entry?.category_id ?? c?.category_id ?? null });
  }

  if (kind === 'borrowed' || kind === 'lent') {
    const lent = kind === 'lent', has = accounts.filter(hasMoney), back = lent ? 'credit' : 'debit';
    const there = (s?.payments ?? []).filter(t => t.direction !== back).reduce((n, t) => n + paise(t.amount), 0);      // what entries say already
    const v = await formDialog(c ? `Change ${c.name}` : KINDS[kind].label, [
      { name: 'name', label: lent ? 'To whom' : 'From whom', required: true, placeholder: 'Rahul' },
      { ...amount, label: 'How much in all (₹)', note: entry ? 'When only a part of that payment is for this, enter that part. The entry then stays as it is.' : null },
      { name: 'made_on', label: 'When', type: 'date', required: true, max: today() },
      { name: 'starts_on', label: lent ? 'To come back by' : 'To pay back by', type: 'date', note: 'Leave it empty when you did not agree on a day.' },
      !c && !entry && { name: 'method', label: lent ? 'Also take it off' : 'Also put it in', type: 'select', options: [['', 'No account'], ...of(has)], note: ONLY_IF },
    ].filter(Boolean), c ? { ...c, amount: plain(s.dues[0].total) } : { made_on: today(), ...from, ...(entry && { made_on: entry.occurred_on }) },
    { check: v => paise(sum(v.amount)) < there ? `Its entries say ${fromPaise(there)} already` : !sum(v.amount) ? 'Enter the amount' : null });
    if (!v) return null;
    const all = paise(sum(v.amount)), row = { kind, name: v.name, made_on: v.made_on, starts_on: v.starts_on || null, due_day: v.starts_on ? Number(v.starts_on.slice(8)) : null, payee: null, payee_key: null };
    if (c) return save({ ...row, amount: (all - there) / 100 });
    if (entry) return all < paise(entry.amount) ? saved(null, { ...row, amount: all / 100 }) : save({ ...row, amount: (all - paise(entry.amount)) / 100 });
    if (!v.method) return save({ ...row, amount: all / 100 });
    const steps = await save({ ...row, amount: 0 });
    return [...await saveEntry(await db.commitments.get(steps[0].id), { amount: all / 100, day: v.made_on, method: v.method, direction: lent ? 'debit' : 'credit' }), ...steps];
  }

  const loan = kind === 'loan', open = s && (s.due ?? s.next);
  const usual = categories.find(x => ['bills', 'bills & utilities'].includes(x.name.toLowerCase()))?.id ?? '';
  const v = await formDialog(c ? `Change ${c.name}` : KINDS[kind].label, [
    { name: 'name', label: 'Name', required: true, placeholder: loan ? 'Car loan' : 'House rent' },
    { ...amount, label: loan ? 'Instalment (₹)' : 'Amount each time (₹)', note: open ? 'Another amount counts from the next one that is not paid.' : null },
    { name: 'starts_on', label: 'Next one due on', type: 'date', required: !s || !!open },
    !loan && { name: 'every', label: 'How often', type: 'select', options: EVERY },
    { name: 'times', label: 'How many are left', inputmode: 'numeric', pattern: `0|${MANY}`, ...optional, note: loan ? 'With the next one. Then all that is left counts in what you owe.' : 'Leave it empty when it has no end.' },
    loan && { name: 'times_all', label: 'How many in all', inputmode: 'numeric', pattern: MANY, ...optional },
    { name: 'payee', label: 'Paid to', ...optional, note: 'As your bank writes it. Then its SMS ticks it off by name. Without it, by the amount.' },
    { name: 'payment_method_id', label: 'Paid from', type: 'select', options: [['', 'Not set'], ...of(accounts)] },
    { name: 'category_id', label: 'Category', type: 'select', options: [['', 'No category'], ...of(categories.filter(x => x.kind === 'expense').sort((a, b) => a.sort_order - b.sort_order))] },
  ].filter(Boolean), c ? { ...c, starts_on: open?.due, times: s.timesLeft ?? '' }
    : { every: 1, category_id: usual, ...from, ...(entry && { starts_on: inMonth(entry.occurred_on, Number(entry.occurred_on.slice(8)), 1) }) },
  { check: v => !sum(v.amount) ? 'Enter the amount' : v.times_all && Number(v.times || 0) > Number(v.times_all) ? 'More are left than there are in all' : null });
  if (!v) return null;
  const payee = v.payee || null, times = v.times === '' ? null : Number(v.times), every = loan ? 1 : Number(v.every);
  const row = { kind, name: v.name, amount: sum(v.amount), every, times_all: loan && v.times_all ? Number(v.times_all) : null, payee, payee_key: payee === (c?.payee ?? null) ? c?.payee_key ?? null : entry && payee === entry.merchant ? entry.merchant_key : merchantKey(payee),
    payment_method_id: v.payment_method_id || null, category_id: v.category_id || null };
  const starts = v.starts_on && { starts_on: v.starts_on, due_day: Number(v.starts_on.slice(8)) };
  if (!c || (!open && starts)) return save({ ...row, ...starts, times, counts_from: starts ? countsFrom(v.starts_on, kind, now(), localDay) : null });
  if (row.amount === c.amount && every === c.every && v.starts_on === open?.due && times === s.timesLeft || !open) return save(row);
  // Another schedule goes on from the oldest month that is not paid. What paid the earlier ones is kept as theirs
  const { settled, ...goes } = goesOn(s, now()), before = s.dues.filter(b => b.state === 'paid' && b.due < open.due);
  const more = [];
  for (const b of settled) more.push(...(b.reminder.done_at ? [] : await month(b, { done_at: b.payments.at(-1)?.created_at ?? now() })));
  more.push(...await saveMany(before.flatMap(b => b.payments).filter(t => t.commitment_id !== c.id).map(t => ({ table: 'transactions', row: { id: t.id, commitment_id: c.id } }))));
  return save({ ...row, ...goes, times: times == null ? null : times + settled.length, ...(v.starts_on !== open.due && starts) }, more);
}

// Writes it, and puts the entry that it was made from under it
async function saved(c, row, entry = null, more = []) {
  if (c) return [...more, ...await saveMany([{ table: 'commitments', row: { id: c.id, ...row } }])];
  const made = await saveRow('commitments', { ...row, created_at: now() });
  const steps = [{ table: 'commitments', id: made.id, before: null }];
  if (entry) steps.push(...await saveMany([{ table: 'transactions', row: { id: entry.id, commitment_id: made.id, ...(isPersonal(made) && { category_id: (await lendingCategory()).id }) } }]));
  return steps;
}

// ---- What kind it is --------------------------------------------------------------------------

const ABOUT = {
  credit_card: ['Credit card', 'With its bill day, due date and limit'], pay_later: ['Pay later app', 'LazyPay, Simpl, Amazon Pay Later: like a card, without a number'],
  fixed: ['Fixed payment', 'Rent, school fees, insurance: the same amount again and again'], loan: ['Loan or EMI', 'Instalments that end one day'], card_emi: ['Card purchase on EMI', 'Its card takes it in instalments'],
  borrowed: ['Money you borrowed', 'From a friend or your family'], lent: ['Money you lent', 'Kept apart from what you owe'],
};
const FROM_ENTRY = { fixed: ['It comes again', 'Rent, school fees, insurance'], loan: ['It is an instalment', 'Of a loan, with more to come'], card_emi: ['The card takes it in instalments', 'Turned into EMI'], borrowed: ['I borrowed this money', 'You owe it until you pay it back'],
  lent: ['I lent this money', 'All of it, or a part'] };

function choose(heading, kinds, about) {
  return new Promise(resolve => {
    let kind = null;
    const dlg = h('dialog', { class: 'sheet kinds' },
      h('div', { class: 'sheet-head' }, h('h3', {}, heading), h('button', { type: 'button', onclick: () => dlg.close(), 'aria-label': 'Close' }, '✕')),
      h('div', { class: 'opts' }, kinds.map(k => h('button', { type: 'button', class: 'opt', onclick: () => { kind = k; dlg.close(); } }, h('span', { class: 'tx-main' }, h('span', {}, about[k][0]), h('small', {}, about[k][1]))))));
    dlg.addEventListener('close', () => { dlg.remove(); resolve(kind); });
    document.body.append(dlg);
    dlg.showModal();
  });
}

// Everything that can be added to the Credit screen. Gives steps for undo(), true for a card, or null
export async function addCredit() {
  const cards = (await canPay()).some(m => m.type === 'credit_card' && !m.pay_later);
  const kind = await choose('What do you want to add?', Object.keys(ABOUT).filter(k => k !== 'card_emi' || cards), ABOUT);
  if (!kind) return null;
  if (kind === 'credit_card' || kind === 'pay_later') return !!await editMethod({ type: 'credit_card', ...(kind === 'pay_later' && { pay_later: true }) }) || null;
  return askCommitment(kind);
}

// The same from an entry that is saved
export async function addToCredit(entry) {
  const methods = await liveRows('payment_methods'), method = accountOf(methods.find(m => m.id === entry.payment_method_id), methods);
  const kinds = entry.direction === 'credit' ? ['borrowed'] : ['fixed', 'loan', ...(method?.type === 'credit_card' && !method.pay_later ? ['card_emi'] : []), 'lent'];
  const kind = await choose('What is it?', kinds, FROM_ENTRY);
  return kind && askCommitment(kind, { entry });
}
