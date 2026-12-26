// Cards, their bills and payments, with invented numbers: what js/cards.js and core/Cards.kt have to agree on.
import { cardsOf } from '../js/cards.js';
import { dayInIndia } from './money-cases.js';

export const card = (id, more) => ({ id, name: id, type: 'credit_card', bank: null, last4: null, keywords: [], archived: false, deleted_at: null, balance: null, balance_at: null, credit_limit: null,
  bill_day: null, pays_from: null, due_day: null, due_after: null, limit_from: null, ...more });
const bank = card('bank', { type: 'bank_account' });
export const bill = (id, card, amount, due_on, more) => ({ id, kind: 'card', payee: card, payee_key: null, amount, min_amount: null, due_on, billed_on: null, bank: null, last4: null, payment_method_id: card,
  raw_sms: null, done_at: null, created_at: '2026-12-06T06:00:00.000Z', deleted_at: null, ...more });
let n = 0;
export const entry = (occurred_on, direction, amount, payment_method_id, category_id, more) => ({ id: `e${String(++n).padStart(3, '0')}`, occurred_on, direction, amount, payment_method_id, category_id, merchant: null, merchant_key: null,
  tags: [], notes: null, source: 'sms', raw_sms: null, ref_no: null, created_at: `${occurred_on}T07:00:00.000Z`, deleted_at: null, ...more });
export const spent = (day, amount, id, more) => entry(day, 'debit', amount, id, 'food', more);
export const back = (day, amount, id) => entry(day, 'credit', amount, id, 'food');
export const paid = (day, amount, id, more) => entry(day, 'credit', amount, id, 'pay', more);
export const sent = (day, amount, more) => entry(day, 'debit', amount, 'bank', 'pay', more);

export const C_CATEGORIES = [{ id: 'food', name: 'Food & dining', kind: 'expense', icon: null }, { id: 'pay', name: 'Card bill payment', kind: 'transfer', icon: 'Card bill payment' },
  { id: 'move', name: 'Transfers', kind: 'transfer', icon: null }, { id: 'cash', name: 'Cashback', kind: 'income', icon: 'Cashback' }];

export const at = (day, time = '06:00:00') => `${day}T${time}.000Z`;
const dec5 = { bill_day: 5, due_day: 25 };                              // made on the 5th, due on the 25th
const one = (name, today, card, reminders, rows, more) => ({ name, today, methods: [card, bank], reminders, rows, ...more });

export const CARD_CASES = [
  one('a bill from an SMS, nothing paid', '2026-12-20', card('a', { ...dec5, credit_limit: 50000 }), [bill('b1', 'a', 10000, '2026-12-25', { billed_on: '2026-12-05', min_amount: 500 })],
    [spent('2026-12-05', 700, 'a'), spent('2026-12-06', 1200.5, 'a'), back('2026-12-10', 200.25, 'a'), spent('2026-11-20', 999, 'a')]),
  one('paid in two parts', '2026-12-24', card('a', dec5), [bill('b1', 'a', 10000, '2026-12-25', { min_amount: 500 })], [paid('2026-12-10', 4000, 'a'), paid('2026-12-24', 6000, 'a'), spent('2026-12-11', 300, 'a')]),
  one('a part of it, before it is due', '2026-12-24', card('a', dec5), [bill('b1', 'a', 10000, '2026-12-25', { min_amount: 500 })], [paid('2026-12-10', 400, 'a')]),
  one('only the minimum, and the day has passed', '2026-12-28', card('a', dec5), [bill('b1', 'a', 10000, '2026-12-25', { min_amount: 500 })], [paid('2026-12-20', 500, 'a')]),
  one('less than the minimum, and the day has passed', '2026-12-28', card('a', dec5), [bill('b1', 'a', 10000, '2026-12-25', { min_amount: 500 })], [paid('2026-12-20', 499.99, 'a')]),
  one('nothing, and the day has passed', '2026-12-26', card('a', dec5), [bill('b1', 'a', 10000, '2026-12-25', { min_amount: 500 })], []),
  one('paid late', '2026-12-29', card('a', dec5), [bill('b1', 'a', 10000, '2026-12-25')], [paid('2026-12-28', 10000, 'a')]),
  one('paid from the bank account: the card said nothing', '2026-12-24', card('a', dec5), [bill('b1', 'a', 10000, '2026-12-25')], [spent('2026-12-08', 2500, 'a'), sent('2026-12-20', 10000)]),
  one('told by both: one payment', '2026-12-24', card('a', dec5), [bill('b1', 'a', 10000, '2026-12-25')], [spent('2026-12-08', 2500, 'a'), sent('2026-12-20', 10000), paid('2026-12-22', 10000, 'a')]),
  { name: 'two equal bills: one payment pays one of them', today: '2026-12-24', methods: [card('a', dec5), card('b', dec5), bank], reminders: [bill('b1', 'a', 5000, '2026-12-25'), bill('b2', 'b', 5000, '2026-12-25')], rows: [sent('2026-12-20', 5000)] },
  { name: 'two equal bills: what the card told of does not pay the other one', today: '2026-12-24', methods: [card('a', dec5), card('b', dec5), bank], reminders: [bill('b1', 'a', 5000, '2026-12-25'), bill('b2', 'b', 5000, '2026-12-25')],
    rows: [sent('2026-12-20', 5000), paid('2026-12-21', 5000, 'b')] },
  { name: 'two equal bills, both paid', today: '2026-12-24', methods: [card('a', dec5), card('b', dec5), bank], reminders: [bill('b1', 'a', 5000, '2026-12-25'), bill('b2', 'b', 5000, '2026-12-25')],
    rows: [sent('2026-12-20', 5000), paid('2026-12-21', 5000, 'b'), sent('2026-12-20', 5000)] },
  one('money back after the bill: never more to pay than you owe', '2026-12-24', card('a', dec5), [bill('b1', 'a', 3000, '2026-12-25')], [back('2026-12-12', 2500, 'a'), spent('2026-12-15', 100, 'a')]),
  one('all of it came back', '2026-12-28', card('a', dec5), [bill('b1', 'a', 3000, '2026-12-25')], [back('2026-12-12', 3000, 'a')]),
  one('paid too much', '2026-12-24', card('a', { ...dec5, credit_limit: 20000 }), [bill('b1', 'a', 3000, '2026-12-25')], [paid('2026-12-12', 3500, 'a')]),
  one('no message: worked out from what you typed', '2026-12-24', card('a', { ...dec5, balance: 8000, balance_at: at('2026-11-20') }), [], [spent('2026-11-19', 50, 'a'), spent('2026-11-25', 1000, 'a'), spent('2026-12-05', 500, 'a'), spent('2026-12-06', 70, 'a')]),
  one('no message, for three months', '2027-02-10', card('a', { ...dec5, balance: 8000, balance_at: at('2026-11-20') }), [],
    [spent('2026-11-25', 1000, 'a'), paid('2026-12-20', 9000, 'a'), spent('2026-12-30', 600, 'a'), spent('2027-01-09', 250.75, 'a'), sent('2027-01-24', 600), cash('2027-02-02', 50.75, 'a')]),
  one('no message, and nothing known: it asks', '2026-12-24', card('a', dec5), [], [spent('2026-11-25', 1000, 'a')]),
  one('no message, and what you typed came after the bill', '2026-12-24', card('a', { ...dec5, balance: 8000, balance_at: at('2026-12-10') }), [], [spent('2026-12-20', 100, 'a')]),
  one('no message, nothing known, but you paid something', '2026-12-24', card('a', dec5), [], [paid('2026-12-20', 1000, 'a')]),
  one('no message, nothing known, and the day has passed', '2026-12-28', card('a', dec5), [], []),
  one('no message, and nothing to pay', '2026-12-28', card('a', { ...dec5, balance: 0, balance_at: at('2026-11-20') }), [], []),
  one('no message, and no due date', '2026-12-28', card('a', { bill_day: 5, balance: 700, balance_at: at('2026-11-20') }), [], []),
  one('the bill day itself: this month’s is made tonight', '2027-01-05', card('a', { ...dec5, balance: 700, balance_at: at('2026-11-20') }), [], [spent('2027-01-05', 60, 'a')]),
  one('the day after', '2027-01-06', card('a', { ...dec5, balance: 700, balance_at: at('2026-11-20') }), [], [spent('2027-01-05', 60, 'a')]),
  one('the bank’s total is not what your entries say', '2027-01-06', card('a', dec5), [bill('b1', 'a', 10000, '2026-12-25', { billed_on: '2026-12-05' }), bill('b2', 'a', 4177, '2027-01-25', { billed_on: '2027-01-05', created_at: at('2027-01-05') })],
    [paid('2026-12-20', 10000, 'a'), spent('2026-12-24', 4000, 'a'), back('2026-12-26', 500, 'a'), cash('2026-12-27', 23, 'a'), spent('2027-01-06', 80, 'a')]),
  one('not all was paid: the next bill has the rest', '2027-01-10', card('a', dec5), [bill('b1', 'a', 10000, '2026-12-25'), bill('b2', 'a', 6300, '2027-01-25', { created_at: at('2027-01-05') })], [paid('2026-12-20', 4000, 'a'), paid('2027-01-05', 100, 'a')]),
  one('a payment on the bill day belongs to the bill before', '2027-01-10', card('a', dec5), [bill('b1', 'a', 10000, '2026-12-25'), bill('b2', 'a', 6300, '2027-01-25', { created_at: at('2027-01-06') })], [paid('2027-01-05', 6300, 'a')]),
  one('you marked it as paid', '2026-12-24', card('a', dec5), [bill('b1', 'a', 10000, '2026-12-25', { done_at: at('2026-12-20') })], [spent('2026-12-08', 2500, 'a'), paid('2026-12-10', 1000, 'a')]),
  one('you marked it as paid long after', '2027-01-10', card('a', dec5), [bill('b1', 'a', 10000, '2026-12-25', { done_at: at('2027-01-09') }), bill('b2', 'a', 700, '2027-01-25', { created_at: at('2027-01-06') })], []),
  one('typed twice, on two devices', '2026-12-24', card('a', dec5), [bill('b1', 'a', 10000, '2026-12-25'), bill('b2', 'a', 10050, '2026-12-24', { raw_sms: 'the bank said so', created_at: at('2026-12-05') })], []),
  one('removed: not worked out again', '2026-12-24', card('a', { ...dec5, balance: 700, balance_at: at('2026-11-20') }), [bill('b1', 'a', 700, '2026-12-25', { deleted_at: at('2026-12-07') })], []),
  one('made on the 31st, in a short month', '2027-03-10', card('a', { bill_day: 31, due_after: 20, balance: 100, balance_at: at('2027-01-15') }), [], [spent('2027-01-31', 1, 'a'), spent('2027-02-01', 2, 'a'), spent('2027-02-28', 4, 'a'), spent('2027-03-01', 8, 'a')]),
  one('over the end of the year', '2027-01-02', card('a', { bill_day: 20, due_day: 8, balance: 900, balance_at: at('2026-12-01') }), [], [spent('2026-12-21', 33, 'a')]),
  { name: 'one limit for three cards', today: '2026-12-24', methods: [card('a', { credit_limit: 100000, balance: 20000, balance_at: at('2026-12-01') }), card('b', { limit_from: 'a', credit_limit: 77, balance: 5000, balance_at: at('2026-12-01') }),
    card('c', { limit_from: 'b', balance: -100, balance_at: at('2026-12-01') }), card('d', { credit_limit: 40000 }), card('e', { credit_limit: 30000, balance: 1500, balance_at: at('2026-12-01') }), bank], reminders: [], rows: [spent('2026-12-03', 1000, 'b')] },
  { name: 'one limit, but not all is known', today: '2026-12-24', methods: [card('a', { credit_limit: 100000, balance: 20000, balance_at: at('2026-12-01') }), card('b', { limit_from: 'a' }), card('x', { limit_from: 'gone', credit_limit: 9000, balance: 0, balance_at: at('2026-12-01') }), bank], reminders: [], rows: [] },
  { name: 'a UPI app pays with the card', today: '2026-12-24', methods: [card('a', dec5), card('upi', { type: 'upi', pays_from: 'a' }), bank], reminders: [bill('b1', 'a', 1000, '2026-12-25')], rows: [spent('2026-12-10', 250, 'upi')] },
  { name: 'bills found by their number, one card is not in the app', today: '2026-12-24', methods: [card('a', { ...dec5, bank: 'SBI', last4: '1046' }), bank],
    reminders: [bill('b1', null, 1000, '2026-12-25', { bank: 'SBI', last4: '1046' }), bill('b2', null, 2000, '2026-12-27', { bank: 'Axis', last4: '7788', min_amount: 100 })], rows: [paid('2026-12-20', 1000, 'a')] },
  { name: 'an archived card, a removed one, and what is due first', today: '2026-12-24', methods: [card('z', { bill_day: 20, due_after: 5, balance: 10, balance_at: at('2026-12-01') }), card('y', dec5), card('old', { archived: true, ...dec5 }), card('open', { archived: true }),
    card('gone', { deleted_at: at('2026-12-01'), ...dec5 }), card('m', {}), bank], reminders: [bill('b1', 'y', 900, '2026-12-28'), bill('b2', 'open', 40, '2026-12-26')], rows: [] },
  one('a bill of nothing', '2026-12-28', card('a', dec5), [bill('b1', 'a', 0, '2026-12-25')], [spent('2026-12-10', 40, 'a')]),
  one('only the minimum is known', '2026-12-24', card('a', { ...dec5, balance: 0, balance_at: at('2026-11-20') }), [bill('b1', 'a', null, '2026-12-25', { min_amount: 200 })], [spent('2026-12-01', 3000, 'a')]),
  one('no bill day: what you typed is older than the bill', '2026-12-24', card('a', { balance: 100, balance_at: at('2026-11-20') }), [bill('b1', 'a', 4000, '2026-12-25')], [paid('2026-12-07', 500, 'a')]),
  one('no bill day: what you typed is newer than the bill', '2026-12-24', card('a', { balance: 1500, balance_at: at('2026-12-15') }), [bill('b1', 'a', 4000, '2026-12-25')], []),
  { name: 'nobody told when the bill was made', today: '2026-12-24', methods: [card('a'), card('b', { balance: 5100, balance_at: '2026-12-01T06:00:00.000Z' }), card('c'), bank],
    reminders: [bill('b1', 'a', 4321, '2026-12-29', { min_amount: 216 })], rows: [spent('2026-12-20', 450, 'a'), spent('2026-12-20', 100, 'b'), paid('2026-12-22', 321, 'a')] },
];
function cash(day, amount, id) { return entry(day, 'credit', amount, id, 'cash'); }

// Card settings and a day: when a bill due then was made, and when one made then is due
export const DAYS = [[{ bill_day: 5, due_day: 25 }, '2026-12-25'], [{ bill_day: 20, due_day: 8 }, '2027-01-08'], [{ bill_day: 18, due_day: 5 }, '2027-01-05'], [{ bill_day: 31, due_after: 20 }, '2027-03-20'],
  [{ bill_day: 25, due_day: 25 }, '2026-12-25'], [{ bill_day: 28, due_day: 31 }, '2027-01-28'], [{ bill_day: 12, due_day: 30 }, '2027-02-12'], [{ due_after: 18 }, '2026-12-25'], [{ bill_day: 3 }, '2026-12-25'], [{}, '2026-12-25'], [{ bill_day: 10, due_after: 5 }, '2026-12-15']]
  .map(([m, day]) => [{ bill_day: null, due_day: null, due_after: null, ...m }, day]);

// Is it the same bill? [what is here, what comes, the cards]
const sbi = card('a', { bank: 'SBI', last4: '1046' }), typed = bill('t', 'a', 9000, '2026-12-25', { billed_on: '2026-12-05', last4: '1046' }), said = (more, sure = true) => ({ ...bill('s', null, 9000, '2026-12-25', { bank: 'SBI', last4: '1046', raw_sms: 'x', ...more }), sure });
export const SAME = [
  [typed, said({ amount: 9100, min_amount: 450, due_on: '2026-12-27' }), [sbi]],                                       // the bank knows better
  [typed, said(), [sbi]], [typed, said({ due_on: '2027-01-25' }), [sbi]],                                              // and this one is of next month
  [{ ...typed, last4: null }, said({ due_on: '2026-12-24' }), [sbi]], [{ ...typed, last4: null }, said({ due_on: '2026-12-24' }), []],
  [{ ...typed, deleted_at: at('2026-12-07') }, said({ due_on: '2026-12-24' }), [sbi]],
  [said({ last4: null, bank: 'HDFC' }), { ...bill('n', 'a', 5, '2026-12-25'), sure: true }, []],
  [said(), said({ billed_on: '2026-12-05' }), [sbi]],                                                                 // only now it says when it was made
];

// Everything that the app shows, without the rows themselves
const billOf = b => ({ id: b.reminder.id, account: b.account?.id ?? null, state: b.state, paid: b.paid, left: b.left, overdue: b.overdue, interest: b.interest, made: b.made, due: b.due, total: b.total, least: b.least, estimated: b.estimated,
  paidOn: b.paidOn, late: b.late, payments: b.payments.map(t => t.id), check: b.check,
  gap: b.gap && { ...b.gap, reasons: b.gap.reasons.map(r => ({ ...r, t: r.t?.id ?? null, other: r.other?.id ?? null })) }, first: b.first });
export function cardAnswers({ today, methods, reminders, rows, commitments = [], deleted = [], waiting = [] }) {
  const { due, cards, totals } = cardsOf({ today, methods, reminders: structuredClone(reminders), rows, commitments, deleted, waiting, categories: C_CATEGORIES, dayOf: dayInIndia });
  return { due: due.map(b => b.reminder.id), totals, cards: cards.map(c => ({ id: c.card.id, owed: c.owed, known: c.known, limit: c.limit, left: c.left, emi: c.emi, shares: c.shares.map(m => m.id), missing: c.missing, extra: c.extra, jumps: c.jumps, since: c.since, next: c.next, bills: c.bills.map(billOf) })) };
}
