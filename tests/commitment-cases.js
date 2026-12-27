// Rent, loans, purchases on EMI and money between friends, with invented numbers: what js/commitments.js and core/Commitments.kt have to agree on.
import { goesOn, countsFrom, inMonth } from '../js/commitments.js';
import { cardsOf } from '../js/cards.js';
import { C_CATEGORIES, cardAnswers } from './card-cases.js';
import { dayInIndia } from './money-cases.js';

const method = (id, more) => ({ id, name: id, type: 'bank_account', bank: null, last4: null, keywords: [], archived: false, deleted_at: null, balance: null, balance_at: null, credit_limit: null,
  bill_day: null, pays_from: null, due_day: null, due_after: null, limit_from: null, ...more });
const bank = method('bank'), card = more => method('card', { type: 'credit_card', bill_day: 5, due_day: 25, ...more });
const at = (day, time = '06:00:00') => `${day}T${time}.000Z`;
const promise = (id, kind, amount, starts_on, more) => ({ id, kind, name: id, payee: null, payee_key: null, amount, price: null, every: 1, starts_on, due_day: starts_on && Number(starts_on.slice(8)), times: null, times_all: null,
  counts_from: null, made_on: null, payment_method_id: null, category_id: null, done_at: null, created_at: at('2026-10-01'), deleted_at: null, ...more });
const rent = more => promise('rent', 'fixed', 15000, '2026-10-05', more), emi = more => promise('loan', 'loan', 4200, '2026-10-10', more);
let n = 0;
const entry = (occurred_on, direction, amount, more) => ({ id: `p${String(++n).padStart(3, '0')}`, occurred_on, direction, amount, payment_method_id: 'bank', category_id: 'food', merchant: null, merchant_key: null, commitment_id: null,
  tags: [], notes: null, source: 'sms', raw_sms: null, ref_no: null, created_at: at(occurred_on, '07:00:00'), deleted_at: null, ...more });
const paid = (day, amount, to, more) => entry(day, 'debit', amount, { merchant_key: to ?? null, ...more }), part = (day, amount, of, more) => paid(day, amount, null, { commitment_id: of, ...more });
const came = (day, amount, of, more) => entry(day, 'credit', amount, { commitment_id: of ?? null, ...more });
const row = (id, of, due_on, more) => ({ id, kind: 'bill', payee: 'rent', payee_key: null, amount: 15000, min_amount: null, due_on, billed_on: null, bank: null, last4: null, payment_method_id: null, commitment_id: of,
  raw_sms: null, done_at: null, created_at: at('2026-11-01'), deleted_at: null, ...more });
const told = (id, kind, amount, due_on, payee_key, more) => row(id, null, due_on, { kind, payee: payee_key, payee_key, amount, raw_sms: 'a message', created_at: at('2026-12-01'), ...more });
const bill = (id, amount, due_on, more) => row(id, null, due_on, { kind: 'card', payee: 'card', amount, payment_method_id: 'card', created_at: at('2026-12-06'), ...more });
const one = (name, today, commitments, rows = [], more) => ({ name, today, methods: [bank], reminders: [], commitments: [].concat(commitments), rows, ...more });

export const COMMITMENT_CASES = [
  one('eleven days before the first one', '2026-09-24', rent()),
  one('ten days before the first one', '2026-09-25', rent()),
  one('one paid, one missed, one due', '2026-12-20', rent(), [part('2026-10-04', 15000, 'rent')]),
  one('one paid, one missed, and the next one is near', '2026-12-26', rent(), [part('2026-10-04', 15000, 'rent'), part('2026-11-04', 15000, 'rent')]),
  one('all paid: the next one is to come', '2026-11-20', rent(), [part('2026-10-04', 15000, 'rent'), part('2026-11-04', 15000, 'rent')]),
  one('all paid, and a part of the next one', '2026-10-20', rent(), [part('2026-10-04', 15000, 'rent'), part('2026-10-10', 5000, 'rent')]),
  { name: 'a card bill and the rent on the same day of next month', today: '2026-12-27', methods: [bank, card({ bill_day: null, due_day: null })], reminders: [bill('b1', 6319.7, '2027-01-02', { min_amount: 3413 })], rows: [], commitments: [rent({ amount: 22000, starts_on: '2027-01-02', due_day: 2 })] },
  one('paid late: it is the month that was missed', '2026-12-20', rent(), [part('2026-10-04', 15000, 'rent'), part('2026-12-02', 15000, 'rent')]),
  one('in parts', '2026-10-20', rent(), [part('2026-10-04', 5000, 'rent'), part('2026-10-09', 4000.5, 'rent')]),
  one('the rest of it', '2026-10-20', rent(), [part('2026-10-04', 5000, 'rent'), part('2026-10-09', 10000, 'rent')]),
  one('with the water in it: one rent, not a bit of the next', '2026-11-20', rent(), [part('2026-10-04', 15500, 'rent')]),
  one('the rest of one month, and most of the next', '2026-11-20', rent(), [part('2026-10-04', 5000, 'rent'), part('2026-11-04', 20000, 'rent')]),
  one('the rest of one month, and a bit of the next', '2026-11-20', rent(), [part('2026-10-04', 3000, 'rent'), part('2026-11-04', 15000, 'rent')]),
  one('two months with the water', '2026-12-20', rent(), [part('2026-11-04', 30500, 'rent')]),
  one('two months at once', '2026-11-20', rent(), [part('2026-10-04', 30000, 'rent')]),
  one('three months at once: one is still to come', '2026-11-20', rent(), [part('2026-10-04', 45000, 'rent')]),
  one('the right amount near the day', '2026-10-20', rent(), [paid('2026-10-12', 15000, 'someone')]),
  one('the right amount, too late', '2026-10-20', rent(), [paid('2026-10-13', 15000, 'someone')]),
  one('the right amount, too early', '2026-10-20', rent(), [paid('2026-09-24', 15000, 'someone')]),
  one('the landlord is known: nobody else counts', '2026-10-20', rent({ payee_key: 'ravi' }), [paid('2026-08-05', 15000, 'ravi'), paid('2026-10-05', 15000, 'someone')]),
  one('the landlord’s name was typed: the right amount counts too', '2026-10-20', rent({ payee_key: 'ravi' }), [paid('2026-10-05', 15000, 'ravi kumar s')]),
  one('the landlord, long after the day', '2026-10-25', rent({ payee_key: 'ravi' }), [paid('2026-10-24', 15000, 'ravi')]),
  one('the landlord, a bit less', '2026-10-25', rent({ payee_key: 'ravi' }), [paid('2026-10-05', 13500, 'ravi')]),
  one('the landlord, half of it', '2026-10-25', rent({ payee_key: 'ravi' }), [paid('2026-10-05', 7500, 'ravi')]),
  one('the landlord, twice in a month', '2026-11-20', rent({ payee_key: 'ravi' }), [paid('2026-10-05', 15000, 'ravi'), paid('2026-10-15', 800, 'ravi'), paid('2026-11-05', 15000, 'ravi')]),
  one('paid to a shop that sends bills of its own', '2026-10-20', rent(), [paid('2026-10-05', 15000, 'bses')], { reminders: [told('r1', 'bill', 900, '2026-10-20', 'bses', { created_at: at('2026-10-02') })] }),
  one('a card bill of the same amount is not the rent', '2026-10-20', rent(), [paid('2026-10-05', 15000, 'cred', { category_id: 'pay' })]),
  one('two of the same amount, one payment', '2026-10-20', [rent(), promise('school', 'fixed', 15000, '2026-10-05')], [paid('2026-10-05', 15000, 'someone')]),
  one('a payment that is part of one is not taken by the other', '2026-10-20', [rent(), promise('school', 'fixed', 15000, '2026-10-05')], [part('2026-10-05', 15000, 'school')]),
  one('part of one that was removed', '2026-10-20', [rent(), promise('school', 'fixed', 900, '2026-10-05', { deleted_at: at('2026-10-06') })], [part('2026-10-05', 15000, 'school')]),
  one('one month skipped', '2026-12-20', rent(), [part('2026-10-04', 15000, 'rent'), part('2026-12-04', 15000, 'rent')], { reminders: [row('r1', 'rent', '2026-11-05', { deleted_at: at('2026-11-02') })] }),
  one('one month marked as paid', '2026-11-20', rent(), [part('2026-11-04', 15000, 'rent')], { reminders: [row('r1', 'rent', '2026-10-05', { done_at: at('2026-10-07') })] }),
  one('one month with another amount and another day', '2026-11-20', rent(), [part('2026-10-04', 15000, 'rent'), part('2026-11-10', 9000, 'rent')], { reminders: [row('r1', 'rent', '2026-11-12', { amount: 16000 })] }),
  one('on the 31st, in short months', '2027-03-31', promise('fees', 'fixed', 100, '2026-12-31')),
  one('every three months', '2027-03-31', promise('school', 'fixed', 9000, '2026-10-15', { every: 3 }), [part('2026-10-14', 9000, 'school')]),
  one('every year, just paid', '2026-10-20', promise('insurance', 'fixed', 12000, '2026-10-15', { every: 12 }), [part('2026-10-14', 12000, 'insurance')]),
  one('every year', '2027-10-05', promise('insurance', 'fixed', 12000, '2026-10-15', { every: 12 }), [part('2026-10-14', 12000, 'insurance')]),
  one('three times and no more', '2027-03-20', rent({ times: 3 }), [part('2026-10-04', 15000, 'rent'), part('2026-11-04', 15000, 'rent'), part('2026-12-04', 15000, 'rent')]),
  one('settled', '2027-03-20', rent({ done_at: at('2026-12-01') }), [part('2026-10-04', 15000, 'rent')]),
  one('counts from the day it was typed', '2026-12-20', rent({ starts_on: '2026-12-05', counts_from: at('2026-12-10') }), [part('2026-11-28', 15000, 'rent'), paid('2026-12-04', 15000, 'someone'), paid('2026-12-10', 15000, 'someone', { created_at: at('2026-12-10', '05:00:00') })]),
  one('counts from that day on', '2026-12-20', rent({ starts_on: '2026-12-05', counts_from: at('2026-12-10') }), [paid('2026-12-10', 15000, 'someone')]),
  one('a loan: all that is still to come', '2026-11-20', emi({ times: 12 }), [part('2026-10-10', 4200, 'loan')]),
  one('a loan paid by autopay', '2026-11-20', emi({ times: 12 }), [paid('2026-10-10', 4200, 'hdfc loan'), paid('2026-11-11', 4200, 'hdfc loan')]),
  one('a loan without an end', '2026-11-20', emi()),
  one('a loan without an end, all paid', '2026-11-20', emi(), [part('2026-10-10', 4200, 'loan'), part('2026-11-10', 4200, 'loan')]),
  one('a loan that is paid in full', '2026-12-20', emi({ times: 2 }), [paid('2026-10-10', 4200, 'x'), paid('2026-11-10', 4200, 'x')]),
  one('a loan, and one instalment paid ahead', '2026-10-20', emi({ times: 12 }), [part('2026-10-10', 4200, 'loan'), part('2026-10-11', 4200, 'loan')]),
  one('a loan, and a part of the next one', '2026-10-20', emi({ times: 12 }), [part('2026-10-10', 4200, 'loan'), part('2026-10-11', 200, 'loan')]),
  one('a message about the same instalment', '2026-12-03', emi({ times: 12, starts_on: '2026-12-10' }), [], { reminders: [told('r1', 'loan', 4200, '2026-12-08', 'hdfc ltd')] }),
  one('a message about another loan', '2026-12-03', emi({ times: 12, starts_on: '2026-12-10' }), [], { reminders: [told('r1', 'loan', 1111, '2026-12-08', 'hdfc ltd')] }),
  one('a message about the same bill, with its own amount', '2026-12-03', promise('light', 'fixed', 900, '2026-12-10', { payee_key: 'bses' }), [paid('2026-12-03', 1234, 'bses')], { reminders: [told('r1', 'bill', 1234, '2026-12-14', 'bses')] }),
  one('a message long before the day', '2026-12-20', promise('light', 'fixed', 900, '2027-01-05', { payee_key: 'bses' }), [], { reminders: [told('r1', 'bill', 1234, '2027-01-04', 'bses')] }),
  one('a message that you removed', '2026-12-20', promise('light', 'fixed', 900, '2026-12-10', { payee_key: 'bses' }), [], { reminders: [told('r1', 'bill', 1234, '2026-12-12', 'bses', { deleted_at: at('2026-12-02') })] }),
  one('borrowed, with a day', '2026-12-20', promise('ravi', 'borrowed', 5000, '2027-01-10', { made_on: '2026-11-01' }), [part('2026-12-01', 2000, 'ravi')]),
  one('borrowed, and the day is near', '2026-12-31', promise('ravi', 'borrowed', 5000, '2027-01-10', { made_on: '2026-11-01' }), [part('2026-12-01', 2000, 'ravi')]),
  one('borrowed, and the day has passed', '2027-01-12', promise('ravi', 'borrowed', 5000, '2027-01-10', { made_on: '2026-11-01' })),
  one('borrowed without a day, and more later', '2026-12-20', promise('ravi', 'borrowed', 5000, null, { made_on: '2026-11-01' }), [came('2026-11-20', 1500, 'ravi'), part('2026-12-01', 2000, 'ravi')]),
  one('borrowed and given back', '2026-12-20', promise('ravi', 'borrowed', 5000, '2026-12-10', { made_on: '2026-11-01' }), [part('2026-12-01', 2000, 'ravi'), part('2026-12-12', 3000, 'ravi')]),
  one('a friend is paid for lunch: never guessed', '2026-12-20', promise('ravi', 'borrowed', 5000, '2026-12-20', { payee_key: 'ravi', made_on: '2026-11-01' }), [paid('2026-12-20', 5000, 'ravi')]),
  one('lent', '2026-12-20', promise('asha', 'lent', 3000, '2026-12-01', { made_on: '2026-11-01' }), [came('2026-12-02', 1000, 'asha'), came('2026-12-03', 2000)]),
  { name: 'a purchase on EMI', today: '2027-01-10', methods: [bank, card({ credit_limit: 100000, balance: 5000, balance_at: at('2026-11-06') })], reminders: [], rows: [entry('2026-11-20', 'debit', 24000, { id: 'phone', payment_method_id: 'card', commitment_id: 'tv' })],
    commitments: [promise('tv', 'card_emi', 2200, '2026-12-05', { price: 24000, times: 12, times_all: 12, payment_method_id: 'card', made_on: '2026-11-22' })] },
  { name: 'a purchase on EMI, and the bank makes its bill two days early', today: '2027-01-04', methods: [bank, card({ credit_limit: 100000 })], reminders: [bill('b1', 7200, '2026-12-25', { billed_on: '2026-12-05' }), bill('b2', 2700, '2027-01-23', { billed_on: '2027-01-03', created_at: at('2027-01-03') })],
    rows: [entry('2026-11-20', 'debit', 24000, { payment_method_id: 'card', commitment_id: 'tv' }), entry('2026-12-20', 'credit', 7200, { payment_method_id: 'card', category_id: 'pay' }), entry('2026-12-22', 'debit', 500, { payment_method_id: 'card' })],
    commitments: [promise('tv', 'card_emi', 2200, '2026-12-05', { price: 24000, times: 12, times_all: 12, payment_method_id: 'card' })] },
  { name: 'an EMI that has run for a while, without its purchase', today: '2026-12-20', methods: [bank, card({ credit_limit: 50000, balance: 1000, balance_at: at('2026-12-06') })], reminders: [], rows: [],
    commitments: [promise('sofa', 'card_emi', 1000, '2026-10-05', { price: 9000, times: 9, times_all: 9, payment_method_id: 'card' })] },
  { name: 'an EMI settled early', today: '2027-01-10', methods: [bank, card({ credit_limit: 100000, balance: 0, balance_at: at('2026-11-06') })], reminders: [], rows: [entry('2026-11-20', 'debit', 24000, { payment_method_id: 'card', commitment_id: 'tv' }), entry('2026-12-20', 'debit', 22500, { payment_method_id: 'card' })],
    commitments: [promise('tv', 'card_emi', 2200, '2026-12-05', { price: 24000, times: 12, times_all: 12, payment_method_id: 'card', done_at: at('2026-12-20') })] },
  { name: 'everything together', today: '2026-12-20', methods: [bank, card({ credit_limit: 50000 }), method('simpl', { type: 'credit_card', pay_later: true, bill_day: 15, due_after: 5, balance: 0, balance_at: at('2026-12-02') })],
    reminders: [bill('b1', 7000, '2026-12-25', { min_amount: 350 }), told('r1', 'bill', 640, '2026-12-22', 'gas')], rows: [entry('2026-12-10', 'debit', 450, { payment_method_id: 'simpl' }), entry('2026-12-18', 'debit', 50, { payment_method_id: 'simpl' })],
    commitments: [rent({ starts_on: '2026-12-05' }), emi({ starts_on: '2026-12-10', times: 5 }), promise('ravi', 'borrowed', 5000, null, { made_on: '2026-11-01' }), promise('asha', 'lent', 3000, null, { made_on: '2026-11-01' }), promise('old', 'lent', 70, null, { done_at: at('2026-12-01') })] },
];

// What is changed on a day, and where the schedule goes on
export const NOW = at('2026-12-20', '09:00:00');
export const GOES_ON = ['one paid, one missed, one due', 'all paid: the next one is to come', 'in parts', 'three months at once: one is still to come', 'a loan: all that is still to come', 'three times and no more', 'one month marked as paid',
  'one paid out of turn'];
COMMITMENT_CASES.push(one('one paid out of turn', '2026-12-20', rent({ times: 6 }), [], { reminders: [row('r1', 'rent', '2026-11-05', { done_at: at('2026-11-07') })] }));
export const FIRST_DAYS = [['2026-12-25', 'fixed'], ['2026-12-30', 'fixed'], ['2026-12-31', 'fixed'], ['2026-12-27', 'loan'], ['2026-12-05', 'loan']];
export const MONTH_DAYS = [['2026-12-31', 31, 2], ['2027-01-31', 31, 1], ['2026-12-05', 5, 0], ['2027-12-01', 29, 2], ['2027-01-15', 15, -1], ['2026-03-31', 31, -1]];

// Everything that the app shows, without the rows themselves
export function commitmentAnswers(c) {
  const { today, methods, reminders, rows, commitments } = c;
  const { commitments: states } = cardsOf({ today, methods, reminders: structuredClone(reminders), rows, commitments, categories: C_CATEGORIES, dayOf: dayInIndia });
  const month = b => b && ({ id: b.reminder.id, day: b.reminder.due_on, state: b.state, paid: b.paid, left: b.left, overdue: b.overdue, total: b.total, now: b.now, stored: b.stored, paidOn: b.paidOn, late: b.late, payments: b.payments.map(t => t.id) });
  const of = s => ({ id: s.commitment.id, dues: s.dues.map(month), due: s.due?.reminder.id ?? null, next: typeof s.next === 'string' ? s.next : month(s.next), left: s.left, counts: s.counts, timesLeft: s.timesLeft, finished: s.finished, overdue: s.overdue, payments: s.payments.map(t => t.id) });
  return { ...cardAnswers(c), commitments: states.map(of) };
}
export function goesOnAnswers(name) {
  const { today, methods, reminders, rows, commitments } = COMMITMENT_CASES.find(c => c.name === name);
  const { settled, ...to } = goesOn(cardsOf({ today, methods, reminders: structuredClone(reminders), rows, commitments, categories: C_CATEGORIES, dayOf: dayInIndia }).commitments[0], NOW);
  return { ...to, settled: settled.map(b => b.due) };
}
export const firstDayAnswers = () => FIRST_DAYS.map(([day, kind]) => countsFrom(day, kind, NOW, dayInIndia));
export const monthDayAnswers = () => MONTH_DAYS.map(([date, day, shift]) => inMonth(date, day, shift));

// Which account an SMS is about, when one of them is a pay later app
export const PAY_LATER = {
  methods: [method('simpl', { name: 'Simpl', type: 'credit_card', pay_later: true, keywords: ['Simpl'] }), method('hdfc', { bank: 'HDFC', last4: '4321' })],
  sms: ['Rs.250 charged to your Simpl account for your order at ZOMATO on 05-11-26.', 'Rs 1250.00 debited from HDFC Bank A/c XX4321 on 05-11-26 to SIMPL TECHNOLOGIES via UPI. Ref 612345678901', 'Rs 90.00 paid to SIMPL on 05-11-26 via UPI. Ref 612345678902'],
  methodIds: ['simpl', 'hdfc', null],
};
