// Checks for js/cards.js, in the same result shape as tests/check.js. The answers are worked out by hand.
import { madeBefore, dueAfter } from '../js/cards.js';
import { alreadyAsked, newerWords, reminderKey, readReminder } from '../js/reminders.js';
import { overview } from '../js/accounts.js';
import { cardsOf } from '../js/cards.js';
import { CARD_CASES, C_CATEGORIES, DAYS, SAME, cardAnswers } from './card-cases.js';
import { dayInIndia } from './money-cases.js';

const seen = new Map(CARD_CASES.map(c => [c.name, cardAnswers(c)]));
const of = (name, id) => { const a = seen.get(name); if (!a) throw new Error(`No case "${name}"`); return id ? a.cards.find(c => c.id === id) : a.cards[0]; };
const bill = (name, id) => (b => [b.state, b.paid, b.left, b.overdue])(of(name, id).bills[0]);
const owed = (name, id) => of(name, id).owed;
const sum = name => seen.get(name).totals;
const check = (name, i = 0) => (c => c && [c.before.paise, c.sums.spent, c.sums.refund + c.sums.cashback, c.sums.billIn + c.bank, c.expected, c.difference])(of(name).bills[i].check);

const cases = [
  ['the bill, and what came after it', [bill('a bill from an SMS, nothing paid'), owed('a bill from an SMS, nothing paid')], [['open', 0, 1000000, false], 1000000 + 120050 - 20025]],
  ['the bill day itself is in the bill, the next day is not', of('a bill from an SMS, nothing paid').since.spent, 120050],
  ['what is left of the limit', of('a bill from an SMS, nothing paid').left, 5000000 - 1100025],
  ['the next bill', of('a bill from an SMS, nothing paid').next, { made: '2027-01-05', due: '2027-01-25' }],
  ['all of it in two parts', [bill('paid in two parts'), owed('paid in two parts'), of('paid in two parts').bills[0].paidOn, of('paid in two parts').bills[0].late], [['paid', 1000000, 0, false], 30000, '2026-12-24', false]],
  ['a part of it', [bill('a part of it, before it is due'), sum('a part of it, before it is due').minimum], [['part', 40000, 960000, false], 10000]],
  ['the minimum: not overdue, but it costs interest', [bill('only the minimum, and the day has passed'), of('only the minimum, and the day has passed').bills[0].interest], [['part', 50000, 950000, false], true]],
  ['one paisa less than the minimum: overdue', [bill('less than the minimum, and the day has passed'), of('less than the minimum, and the day has passed').bills[0].interest], [['part', 49999, 950001, true], false]],
  ['nothing paid: overdue', [bill('nothing, and the day has passed'), sum('nothing, and the day has passed').overdue], [['open', 0, 1000000, true], 1]],
  ['paid late', [of('paid late').bills[0].paidOn, of('paid late').bills[0].late], ['2026-12-28', true]],
  ['from the bank account: it lowers what you owe too', [bill('paid from the bank account: the card said nothing'), owed('paid from the bank account: the card said nothing')], [['paid', 1000000, 0, false], 250000]],
  ['told by both: counted once', [bill('told by both: one payment'), owed('told by both: one payment')], [['paid', 1000000, 0, false], 250000]],
  ['two equal bills, one payment', [bill('two equal bills: one payment pays one of them', 'a')[0], bill('two equal bills: one payment pays one of them', 'b')[0]], ['paid', 'open']],
  ['two equal bills, the card said which', [bill('two equal bills: what the card told of does not pay the other one', 'a')[0], bill('two equal bills: what the card told of does not pay the other one', 'b')[0]], ['open', 'paid']],
  ['two equal bills, two payments', [bill('two equal bills, both paid', 'a')[0], bill('two equal bills, both paid', 'b')[0], owed('two equal bills, both paid', 'a'), owed('two equal bills, both paid', 'b')], ['paid', 'paid', 0, 0]],
  ['money back: not more to pay than you owe', [bill('money back after the bill: never more to pay than you owe'), owed('money back after the bill: never more to pay than you owe')], [['open', 0, 60000, false], 60000]],
  ['all of it came back: nothing to pay', [bill('all of it came back'), seen.get('all of it came back').totals.due], [['paid', 0, 0, false], 0]],
  ['paid too much: below zero', [bill('paid too much'), owed('paid too much'), of('paid too much').left], [['paid', 350000, 0, false], -50000, 2050000]],
  ['worked out from what you typed', [of('no message: worked out from what you typed').bills[0].estimated, bill('no message: worked out from what you typed'), owed('no message: worked out from what you typed')], [true, ['open', 0, 950000, false], 957000]],
  ['worked out, month after month', of('no message, for three months').bills.map(b => [b.made, b.due, b.total, b.state]),
    [['2027-02-05', '2027-02-25', 25075 - 5075, 'open'], ['2027-01-05', '2027-01-25', 60000, 'paid'], ['2026-12-05', '2026-12-25', 900000, 'paid']]],
  ['not known: no number is invented', [of('no message, and nothing known: it asks').bills[0].total, bill('no message, and nothing known: it asks'), owed('no message, and nothing known: it asks'), seen.get('no message, and nothing known: it asks').due.length, sum('no message, and nothing known: it asks').noAmount],
    [null, ['open', 0, null, false], null, 1, 1]],
  ['typed after the bill: what you owe is known, the bill is not', [bill('no message, and what you typed came after the bill'), owed('no message, and what you typed came after the bill')], [['open', 0, null, false], 810000]],
  ['not known, but something was paid: no more reminders', bill('no message, nothing known, but you paid something')[0], 'paid'],
  ['not known, and the day has passed: not called overdue', [bill('no message, nothing known, and the day has passed'), seen.get('no message, nothing known, and the day has passed').due], [['open', 0, null, false], []]],
  ['nothing to pay: not in the list', [bill('no message, and nothing to pay'), seen.get('no message, and nothing to pay').due], [['paid', 0, 0, false], []]],
  ['no due date: the bill is there, but not under what comes up', [bill('no message, and no due date'), of('no message, and no due date').bills[0].due, seen.get('no message, and no due date').due], [['open', 0, 70000, false], null, []]],
  ['on the bill day the last bill is still the last one', [of('the bill day itself: this month’s is made tonight').bills[0].made, of('the bill day itself: this month’s is made tonight').next.made], ['2026-12-05', '2027-01-05']],
  ['the day after it is there', [of('the day after').bills[0].made, of('the day after').bills[0].total, of('the day after').next.made], ['2027-01-05', 76000, '2027-02-05']],
  ['the bank’s total against your entries', check('the bank’s total is not what your entries say'), [1000000, 400000, 52300, 1000000, 347700, 417700 - 347700]],
  ['what you owe goes on from the bank’s total', owed('the bank’s total is not what your entries say'), 417700 + 8000],
  ['the rest is in the next bill, and asked for once', [of('not all was paid: the next bill has the rest').bills.map(b => b.state), seen.get('not all was paid: the next bill has the rest').due, sum('not all was paid: the next bill has the rest').due], [['open', 'part'], ['b2'], 630000]],
  ['a payment on the bill day', of('a payment on the bill day belongs to the bill before').bills.map(b => [b.state, b.paid]), [['open', 0], ['part', 630000]]],
  ['marked as paid: it lowers what you owe', [bill('you marked it as paid'), owed('you marked it as paid')], [['paid', 100000, 0, false], 250000]],
  ['marked as paid after the next bill was made: that has it already', owed('you marked it as paid long after'), 70000],
  ['one bill on two devices: the bank’s own counts', of('typed twice, on two devices').bills.map(b => b.id), ['b2']],
  ['removed: it does not come back as an estimate', of('removed: not worked out again').bills, []],
  ['the 31st in February', of('made on the 31st, in a short month').bills.map(b => [b.made, b.due, b.total]), [['2027-02-28', '2027-03-20', 10700], ['2027-01-31', '2027-02-20', 10100]]],
  ['over the end of the year', of('over the end of the year').bills.map(b => [b.made, b.due, b.total]), [['2026-12-20', '2027-01-08', 90000]]],
  ['one limit is counted once', [['a', 'b', 'c'].map(id => of('one limit for three cards', id).left), sum('one limit for three cards').limit, sum('one limit for three cards').used, sum('one limit for three cards').owed],
    [[7410000, 7410000, 7410000], 13000000, 2590000 + 150000, 2740000]],
  ['a card with a limit but no balance says nothing about what is left', [of('one limit for three cards', 'd').left, sum('one limit for three cards').notKnown], [null, 1]],
  ['one limit, and one of its cards is not known', [of('one limit, but not all is known', 'a').left, of('one limit, but not all is known', 'x').left], [null, 900000]],
  ['UPI with the card counts on the card', owed('a UPI app pays with the card', 'a'), 125000],
  ['a card that is not in the app: its bill is due too', [sum('bills found by their number, one card is not in the app').due, sum('bills found by their number, one card is not in the app').minimum, seen.get('bills found by their number, one card is not in the app').due], [200000, 10000, ['b1', 'b2']]],
  ['what is due first comes first', seen.get('an archived card, a removed one, and what is due first').cards.map(c => c.id), ['z', 'open', 'y', 'm']],
  ['a bill of nothing is not overdue', [bill('a bill of nothing'), owed('a bill of nothing')], [['paid', 0, 0, false], 4000]],
  ['only a minimum: it is no total', [bill('only the minimum is known'), owed('only the minimum is known')], [['open', 0, null, false], 300000]],
  ['no bill day: older than the bill, so the bill counts', [bill('no bill day: what you typed is older than the bill'), of('no bill day: what you typed is older than the bill').bills[0].made], [['part', 50000, 350000, false], null]],
  ['no bill day: newer than the bill, so you owe no more than that', bill('no bill day: what you typed is newer than the bill'), ['open', 0, 150000, false]],
  ['the day of a bill is not known: what you owe has at least the bill', (t => [t.due, t.owed, t.notKnown, t.billOnly])(sum('nobody told when the bill was made')), [400000, 520000 + 400000, 1, 1]],
  ['Accounts says the same as Cards', CARD_CASES.map(c => { const { reminders, rows, methods, today } = c, all = cardsOf({ reminders: structuredClone(reminders), rows, methods, categories: C_CATEGORIES, today, dayOf: dayInIndia });
    return overview({ methods, categories: C_CATEGORIES, rows, month: today.slice(0, 7), today, dayOf: dayInIndia, cards: all.cards }).owe === all.totals.owed; }).includes(false), false],
  ['made and due', DAYS.map(([m, day]) => `${madeBefore(m, day)} ${dueAfter(m, day)}`),
    ['2026-12-05 2027-01-25', '2026-12-20 2027-02-08', '2026-12-18 2027-02-05', '2027-02-28 2027-04-09', '2026-11-25 2027-01-25', '2026-12-28 2027-02-28', '2027-01-12 2027-02-28', '2026-12-07 2027-01-12', '2026-12-03 null', 'null null', '2026-12-10 2026-12-20']],
  ['the same bill, typed and from its SMS', SAME.map(([here, r, methods]) => [!!alreadyAsked(r, [here], methods), (c => c && [c.amount, c.due_on])(newerWords(here, r))]),
    [[true, [9100, '2026-12-27']], [true, null], [false, null], [true, [9000, '2026-12-24']], [false, [9000, '2026-12-24']], [false, null], [false, [5, '2026-12-25']], [true, [9000, '2026-12-25']]]],
  ['a card without a number is known by itself', reminderKey(SAME[6][1]), ':due:card|a|2026-12-25'],
  ['when the bill was made', ['dated 15/12/2026', 'statement generated on 15-Dec-26', 'Total due as on 15-Dec-26:', 'Bill date: 15 Dec', 'Total due as on 01-Jan-27', 'dated 15/01/2027'].map(s =>
    readReminder(`Your SBI Credit Card XX1046 ${s} Total Amount Due Rs 100. Pay by 05/01/2027.`, '2027-01-02').billed_on), ['2026-12-15', '2026-12-15', '2026-12-15', '2026-12-15', null, null]],
];

export function cardResults() {
  return cases.map(([name, got, expected]) => {
    const pass = JSON.stringify(got) === JSON.stringify(expected);
    return { name: `cards: ${name}`, sms: '', got: { value: got }, diffs: pass ? [] : [{ field: 'value', expected, got }], pass };
  });
}
