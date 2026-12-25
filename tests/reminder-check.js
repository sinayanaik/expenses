// Checks for js/reminders.js, in the same result shape as tests/check.js.
import { readReminder, titleOf, alreadyAsked, newerWords, reminderKey } from '../js/reminders.js';
import { comingUp } from '../js/cards.js';
import { FIXTURES } from './fixtures.js';
import { RECEIVED, REMINDER_SMS, NOT_REMINDERS, REMINDERS, R_ROWS, R_METHODS, R_CATEGORIES, R_TODAY, AGAIN } from './reminder-cases.js';
import { dayInIndia } from './money-cases.js';

const seen = comingUp({ reminders: REMINDERS, rows: R_ROWS, methods: R_METHODS, categories: R_CATEGORIES, today: R_TODAY, dayOf: dayInIndia });
const one = id => { const c = seen.find(x => x.reminder.id === id); return c && [c.state, c.paid, c.left, c.overdue]; };
const key = sms => reminderKey(readReminder(sms, RECEIVED));

const cases = [
  ...REMINDER_SMS.map(([sms, want]) => { const r = readReminder(sms, RECEIVED); return [`reads "${sms.slice(0, 50)}…"`, r && Object.fromEntries(Object.keys(want).map(k => [k, r[k]])), want]; }),
  ...NOT_REMINDERS.map(sms => [`not a reminder: "${sms.slice(0, 50)}…"`, readReminder(sms, RECEIVED), null]),
  ['no payment sample is taken for a reminder', FIXTURES.filter(f => !f.expect.notTxn && readReminder(f.sms, '2026-10-26')).map(f => f.name), []],
  ['the next one first', seen.map(c => c.reminder.id), ['emi before', 'last bill', 'airtel', 'late', 'by hand', 'gym one', 'gym two', 'netflix', 'gas part', 'with a fee', 'paid from savings', 'emi', 'part paid', 'only a minimum']],
  ['card: what came in on it counts, from the statement on', one('part paid'), ['part', 534550, 699950, false]],
  ['card: the bill before is paid with what came before the new one', one('last bill'), ['paid', 900000, 0, false]],
  ['card: paid from the bank account', one('paid from savings'), ['paid', 456000, 0, false]],
  ['card: only the minimum is known', one('only a minimum'), ['open', 0, null, false]],
  ['bill: ticked off by its payment', one('airtel'), ['paid', 58982, 0, false]],
  ['bill: too late, and a payment from before does not count', one('late'), ['open', 0, 124000, true]],
  ['bill: a part of it', one('gas part'), ['part', 40000, 60000, false]],
  ['bill: with a fee on top', one('with a fee'), ['paid', 30400, 0, false]],
  ['loan: two months are two reminders', [one('emi before'), one('emi')], [['open', 0, 543000, true], ['open', 0, 543000, false]]],
  ['one payment ticks off one of two', [one('gym one')[0], one('gym two')[0]], ['paid', 'open']],
  ['what you marked, removed, or is long gone', [one('by hand')[0], one('removed'), one('long ago'), one('never came')], ['paid', undefined, undefined, undefined]],
  ['titles', ['part paid', 'only a minimum', 'emi', 'netflix'].map(id => titleOf(seen.find(c => c.reminder.id === id))), ['My SBI card', 'Axis Credit Card ••7788', 'HDFC loan ••3344', 'Netflix']],
  ['asked again', AGAIN.map(([here, r]) => [!!alreadyAsked(r, [here]), newerWords(here, r)?.amount ?? null]),
    [[true, 620], [true, null], [true, null], [true, null], [true, null], [false, null], [false, null], [true, null]]],
  ['one bill, one id', [key(REMINDER_SMS[0][0]), key(REMINDER_SMS[1][0]), key(REMINDER_SMS[6][0]), key(REMINDER_SMS[11][0])],
    [':due:card|1046|2027-01-05', ':due:card|1046|2027-01-05', ':due:autopay|netflix|2026-12-28|649.00', ':due:bill|airtel|2026-12-28']],
];

export function reminderResults() {
  return cases.map(([name, got, expected]) => {
    const pass = JSON.stringify(got) === JSON.stringify(expected);
    return { name: `reminders: ${name}`, sms: '', got: { value: got }, diffs: pass ? [] : [{ field: 'value', expected, got }], pass };
  });
}
