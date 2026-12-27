// Checks for js/commitments.js, in the same result shape as tests/check.js. The answers are worked out by hand.
import { overview } from '../js/accounts.js';
import { cardsOf } from '../js/cards.js';
import { parseSms } from '../js/parser/parse.js';
import { matchPaymentMethod } from '../js/parser/resolve.js';
import { C_CATEGORIES } from './card-cases.js';
import { COMMITMENT_CASES, PAY_LATER, commitmentAnswers, goesOnAnswers, firstDayAnswers, monthDayAnswers } from './commitment-cases.js';
import { dayInIndia } from './money-cases.js';

const seen = new Map(COMMITMENT_CASES.map(c => [c.name, commitmentAnswers(c)]));
const all = name => { const a = seen.get(name); if (!a) throw new Error(`No case "${name}"`); return a; };
const of = (name, id) => { const { commitments } = all(name); return id ? commitments.find(c => c.id === id) : commitments[0]; };
const months = (name, id) => of(name, id).dues.map(b => [b.day, b.state, b.left / 100]);
const states = (name, id) => of(name, id).dues.map(b => b.state);
const owes = (name, id) => { const c = of(name, id); return [c.counts / 100, c.left / 100, c.timesLeft]; };
const total = name => (t => [t.due / 100, t.owed == null ? null : t.owed / 100, t.bills, t.overdue])(all(name).totals);
const card = (name, id = 'card') => all(name).cards.find(c => c.id === id);

const cases = [
  ['eleven days before: it is owed, but not to be paid now', [months('eleven days before the first one'), total('eleven days before the first one'), of('eleven days before the first one').next.day], [[], [0, 15000, 0, 0], '2026-10-05']],
  ['ten days before: it is to be paid now', [months('ten days before the first one'), total('ten days before the first one'), of('ten days before the first one').next.day], [[['2026-10-05', 'open', 15000]], [15000, 15000, 1, 0], '2026-11-05']],
  ['rent that is due next month counts beside the card bill of that day', [total('a card bill and the rent on the same day of next month'), all('a card bill and the rent on the same day of next month').due], [[28319.7, 28319.7, 2, 0], ['b1', 'due|rent|2027-01-02']]],
  ['a missed month stays, so two count', [months('one paid, one missed, one due'), total('one paid, one missed, one due')], [[['2026-10-05', 'paid', 0], ['2026-11-05', 'open', 15000], ['2026-12-05', 'open', 15000]], [30000, 30000, 2, 2]]],
  ['a missed month, and the next one is added once it is near', total('one paid, one missed, and the next one is near'), [30000, 30000, 2, 1]],
  ['all paid: the next one is owed, but not to be paid now', [total('all paid: the next one is to come'), of('all paid: the next one is to come').next.day, of('all paid: the next one is to come').due], [[0, 15000, 0, 0], '2026-12-05', null]],
  ['of the next one, what is paid already is not owed', [total('all paid, and a part of the next one'), of('all paid, and a part of the next one').next.state], [[0, 10000, 0, 0], 'part']],
  ['paid late: the oldest month is paid first', [months('paid late: it is the month that was missed'), of('paid late: it is the month that was missed').dues[1].late], [[['2026-10-05', 'paid', 0], ['2026-11-05', 'paid', 0], ['2026-12-05', 'open', 15000]], true]],
  ['a part of it', [months('in parts'), total('in parts')], [[['2026-10-05', 'part', 5999.5]], [5999.5, 5999.5, 1, 1]]],
  ['the rest of it: paid on the day of the last part', [states('the rest of it'), of('the rest of it').dues[0].paidOn], [['paid'], '2026-10-09']],
  ['₹500 more than the rent is not a part of the next one', months('with the water in it: one rent, not a bit of the next'), [['2026-10-05', 'paid', 0], ['2026-11-05', 'open', 15000]]],
  ['the rest of October in November’s payment', [months('the rest of one month, and most of the next'), months('the rest of one month, and a bit of the next')], [[['2026-10-05', 'paid', 0], ['2026-11-05', 'part', 5000]], [['2026-10-05', 'paid', 0], ['2026-11-05', 'part', 12000]]]],
  ['two rents and ₹500: the third month is not begun', months('two months with the water'), [['2026-10-05', 'paid', 0], ['2026-11-05', 'paid', 0], ['2026-12-05', 'open', 15000]]],
  ['two rents in one payment', states('two months at once'), ['paid', 'paid']],
  ['one ahead: the next one is the month after', [states('three months at once: one is still to come'), of('three months at once: one is still to come').next.day], [['paid', 'paid', 'paid'], '2027-01-05']],
  ['the right amount counts within seven days', ['the right amount near the day', 'the right amount, too late', 'the right amount, too early'].flatMap(n => states(n)), ['paid', 'open', 'open']],
  ['once the bank’s name for the landlord is known, the same amount to someone else is not the rent', states('the landlord is known: nobody else counts'), ['open']],
  ['until then the amount decides', states('the landlord’s name was typed: the right amount counts too'), ['paid']],
  ['the landlord’s name counts until the next month', of('the landlord, long after the day').dues.map(b => [b.state, b.late]), [['paid', true]]],
  ['a tenth less is that month’s, half is a part', [states('the landlord, a bit less'), months('the landlord, half of it')], [['paid'], [['2026-10-05', 'part', 7500]]]],
  ['something small to the landlord is no month', states('the landlord, twice in a month'), ['paid', 'paid']],
  ['the payee has a bill of its own', states('paid to a shop that sends bills of its own'), ['open']],
  ['a card bill is not the rent', states('a card bill of the same amount is not the rent'), ['open']],
  ['one payment pays one of two', [states('two of the same amount, one payment', 'rent'), states('two of the same amount, one payment', 'school')], [['paid'], ['open']]],
  ['what you said it is for decides', [states('a payment that is part of one is not taken by the other', 'rent'), states('a payment that is part of one is not taken by the other', 'school')], [['open'], ['paid']]],
  ['part of one that is gone: an entry like any other', states('part of one that was removed'), ['paid']],
  ['a skipped month is not owed, and the payment after it is for the month after it', [months('one month skipped'), total('one month skipped')], [[['2026-10-05', 'paid', 0], ['2026-12-05', 'paid', 0]], [0, 15000, 0, 0]]],
  ['marked as paid', [states('one month marked as paid'), of('one month marked as paid').dues[0].paidOn], [['paid', 'paid'], '2026-10-07']],
  ['one month with its own amount and day', months('one month with another amount and another day'), [['2026-10-05', 'paid', 0], ['2026-11-12', 'part', 7000]]],
  ['the 31st in short months', [months('on the 31st, in short months').map(m => m[0]), of('on the 31st, in short months').next.day], [['2026-12-31', '2027-01-31', '2027-02-28', '2027-03-31'], '2027-04-30']],
  ['every three months', [months('every three months'), of('every three months').next.day], [[['2026-10-15', 'paid', 0], ['2027-01-15', 'open', 9000]], '2027-04-15']],
  ['once a year', [months('every year'), total('every year')], [[['2026-10-15', 'paid', 0], ['2027-10-15', 'open', 12000]], [12000, 12000, 1, 0]]],
  ['once a year, just paid: next year’s is owed', [total('every year, just paid'), of('every year, just paid').next.day], [[0, 12000, 0, 0], '2027-10-15']],
  ['three times and no more', [of('three times and no more').finished, total('three times and no more')], [true, [0, null, 0, 0]]],
  ['settled: nothing more', [owes('settled'), total('settled')], [[0, 0, 0], [0, null, 0, 0]]],
  ['what was paid before it was added does not count', [states('counts from the day it was typed'), states('counts from that day on')], [['open'], ['paid']]],
  ['a loan counts in full, and one instalment is due', [owes('a loan: all that is still to come'), total('a loan: all that is still to come')], [[46200, 46200, 11], [4200, 46200, 1, 1]]],
  ['autopay ticks off its instalments', [states('a loan paid by autopay'), owes('a loan paid by autopay')], [['paid', 'paid'], [42000, 42000, 10]]],
  ['a loan without an end: the unpaid months', owes('a loan without an end'), [8400, 8400, null]],
  ['a loan without an end, all paid: the next one', [owes('a loan without an end, all paid'), total('a loan without an end, all paid')], [[4200, 0, null], [0, 4200, 0, 0]]],
  ['a loan that is paid in full', [of('a loan that is paid in full').finished, total('a loan that is paid in full')], [true, [0, null, 0, 0]]],
  ['paid ahead', [owes('a loan, and one instalment paid ahead'), of('a loan, and one instalment paid ahead').next.day], [[42000, 42000, 10], '2026-12-10']],
  ['a part of the next one lowers what is left', [owes('a loan, and a part of the next one'), total('a loan, and a part of the next one')[0]], [[46000, 46000, 11], 0]],
  ['a message about it is the same instalment, on the day it says', [months('a message about the same instalment'), all('a message about the same instalment').due, total('a message about the same instalment')], [[['2026-12-08', 'open', 4200]], ['r1'], [4200, 50400, 1, 0]]],
  ['a message about something else is a bill of its own', all('a message about another loan').due.length, 2],
  ['the amount of the message counts', months('a message about the same bill, with its own amount'), [['2026-12-14', 'paid', 0]]],
  ['told long before its day: it is to be paid from then on', months('a message long before the day'), [['2027-01-04', 'open', 1234]]],
  ['a removed message: that month is gone', [months('a message that you removed'), of('a message that you removed').next.day], [[], '2027-01-10']],
  ['borrowed: owed from the first day, to be paid from ten days before', [total('borrowed, with a day'), total('borrowed, and the day is near'), total('borrowed, and the day has passed')], [[0, 3000, 0, 0], [3000, 3000, 1, 0], [5000, 5000, 1, 1]]],
  ['borrowed more', [owes('borrowed without a day, and more later'), all('borrowed without a day, and more later').due], [[4500, 4500, null], []]],
  ['given back', (c => [c.finished, c.dues[0].paidOn, c.dues[0].late])(of('borrowed and given back')), [true, '2026-12-12', true]],
  ['money to a friend is never guessed', owes('a friend is paid for lunch: never guessed'), [5000, 5000, null]],
  ['lent: what others owe you is no debt', [of('lent').left / 100, total('lent'), all('lent').totals.lent / 100], [2000, [0, null, 0, 0], 2000]],
  ['on EMI: the price comes off the running bill, and each bill gets an instalment', [card('a purchase on EMI').bills.map(b => b.total / 100), card('a purchase on EMI').owed / 100], [[5000 + 2200 + 2200, 5000 + 2200], 9400]],
  ['on EMI: what is still to come counts, and the price takes up the limit', [owes('a purchase on EMI'), total('a purchase on EMI')[1], card('a purchase on EMI').left / 100], [[22000, 22000, 10], 31400, 100000 - 9400 - 20000]],
  ['on EMI: a bill that comes two days early has it already', [card('a purchase on EMI, and the bank makes its bill two days early').bills[0].check.difference, owes('a purchase on EMI, and the bank makes its bill two days early')[2]], [0, 10]],
  ['on EMI, without its purchase', [owes('an EMI that has run for a while, without its purchase'), card('an EMI that has run for a while, without its purchase').owed / 100, card('an EMI that has run for a while, without its purchase').left / 100], [[6000, 6000, 6], 1000, 50000 - 1000 - 6000]],
  ['on EMI, settled early: no more instalments', [owes('an EMI settled early'), card('an EMI settled early').owed / 100], [[0, 0, 0], 2200 + 22500]],
  ['everything together', [total('everything together'), all('everything together').totals.lent / 100, all('everything together').totals.minimum / 100, all('everything together').totals.cardBills], [[7000 + 450 + 15000 + 4200, 7000 + 500 + 15000 + 21000 + 5000, 4, 2], 3000, 350, 2]],
  ['the list has them in the order of their days', all('everything together').due, ['due|rent|2026-12-05', 'due|loan|2026-12-10', 'est|simpl|2026-12-15', 'r1', 'b1']],
  ['changed on 20 December: where it goes on', [goesOnAnswers('one paid, one missed, one due'), goesOnAnswers('a loan: all that is still to come')].map(g => [g.starts_on, g.times, g.counts_from]), [['2026-11-05', null, '2026-12-20T09:00:00.000Z'], ['2026-11-10', 11, '2026-12-20T09:00:00.000Z']]],
  ['changed: a month that is paid in part keeps that part', goesOnAnswers('in parts').counts_from, '2026-10-04T06:59:59.999Z'],
  ['changed: a later month that was paid stays paid', (g => [g.starts_on, g.times, g.settled])(goesOnAnswers('one paid out of turn')), ['2026-10-05', 6, ['2026-11-05']]],
  ['a new one: payments a few days before the first day count', firstDayAnswers(), ['2026-12-15T00:00:00.000Z', '2026-12-20T09:00:00.000Z', '2026-12-20T09:00:00.000Z', '2026-12-20T09:00:00.000Z', '2026-11-28T00:00:00.000Z']],
  ['a day of the month, some months away', monthDayAnswers(), ['2027-02-28', '2027-02-28', '2026-12-05', '2028-02-29', '2026-12-15', '2026-02-28']],
  ['Accounts says the same as Credit', COMMITMENT_CASES.filter(c => { const { reminders, today } = c, { cards, totals } = cardsOf({ ...c, reminders: structuredClone(reminders), categories: C_CATEGORIES, dayOf: dayInIndia });
    return overview({ ...c, categories: C_CATEGORIES, month: today.slice(0, 7), dayOf: dayInIndia, cards, promised: totals.promised }).owe !== totals.owed; }).map(c => c.name), []],
  ['a pay later app is known by its name, but paying it is not spending with it', PAY_LATER.sms.map(sms => matchPaymentMethod(parseSms(sms), PAY_LATER.methods).method?.id ?? null), PAY_LATER.methodIds],
];

export function commitmentResults() {
  return cases.map(([name, got, expected]) => {
    const pass = JSON.stringify(got) === JSON.stringify(expected);
    return { name: `commitments: ${name}`, sms: '', got: { value: got }, diffs: pass ? [] : [{ field: 'value', expected, got }], pass };
  });
}
