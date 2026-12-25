// Bills that your entries do not add up to, with invented numbers: what js/gaps.js and core/Gaps.kt have to agree on.
import { card, bill, entry, spent, back, paid, sent, at } from './card-cases.js';

const dec5 = { bill_day: 5, due_day: 25, last4: '1046' }, bank = card('bank', { type: 'bank_account', last4: '4321' });
const DEC = bill('b1', 'a', 10000, '2026-12-25', { billed_on: '2026-12-05' });
const jan = (amount, more) => bill('b2', 'a', amount, '2027-01-25', { billed_on: '2027-01-05', created_at: at('2027-01-06'), ...more });
const feb = amount => bill('b3', 'a', amount, '2027-02-25', { billed_on: '2027-02-05', created_at: at('2027-02-06') });
const full = () => paid('2026-12-20', 10000, 'a');                        // the bill of December, on time
const nowhere = (day, amount, more) => spent(day, amount, null, { source: 'manual', ...more });
const says = (day, amount, limit, id = 'a', more) => spent(day, amount, id, { raw_sms: `Spent INR ${amount} using Axis Bank Credit Card no. XX3040 on ${day}. Avl limit: INR ${limit}.`, ...more });
// The bill of December was paid, the one of January is `amount`
const one = (name, amount, rows, more) => ({ name, today: '2027-01-10', methods: [card('a', dec5), bank], reminders: [DEC, jan(amount)], rows: [full(), ...rows], ...more });
const gone = (day, amount) => spent(day, amount, 'a', { deleted_at: at('2027-01-02') });
const shop = name => ({ merchant: name, merchant_key: name });

export const GAP_CASES = [
  one('every entry is there', 4000, [spent('2026-12-24', 4000, 'a')]),
  one('less than a rupee is rounding', 4000.6, [spent('2026-12-24', 4000, 'a')]),
  one('bought on the bill day, and in the next bill', 4000, [spent('2026-12-24', 4000, 'a'), spent('2027-01-05', 500, 'a')]),
  one('and then the next bill adds up too', 4000, [spent('2026-12-24', 4000, 'a'), spent('2027-01-05', 500, 'a'), paid('2027-01-20', 4000, 'a'), spent('2027-01-15', 300, 'a')], { today: '2027-02-10', reminders: [DEC, jan(4000), feb(800)] }),
  one('all purchases of the last three days', 3950, [spent('2026-12-24', 4000, 'a'), spent('2027-01-03', 100, 'a'), spent('2027-01-04', 200, 'a'), paid('2027-01-04', 50, 'a'), spent('2027-01-05', 300, 'a')]),
  one('four days before is not the last days', 4000, [spent('2026-12-24', 4000, 'a'), spent('2027-01-02', 500, 'a')]),
  one('a payment that comes with the next bill', 4000, [spent('2026-12-24', 4000, 'a'), paid('2027-01-04', 1000, 'a')]),
  one('nobody knows what is missing', 7000, [spent('2026-12-24', 4000, 'a')]),
  one('you deleted it', 4640, [spent('2026-12-24', 4000, 'a')], { deleted: [gone('2026-12-22', 640), gone('2026-12-22', 641), gone('2026-11-22', 640)] }),
  one('you deleted it because it was there twice', 4640, [spent('2026-12-24', 4000, 'a'), spent('2026-12-23', 640, 'a')], { deleted: [gone('2026-12-22', 640)], reminders: [DEC, jan(5280)] }),
  one('it has no account', 4640, [spent('2026-12-24', 4000, 'a'), nowhere('2026-12-12', 640), nowhere('2026-12-30', 90)]),
  one('it is on another account, that you chose yourself', 4640, [spent('2026-12-24', 4000, 'a'), spent('2026-12-12', 640, 'bank', { source: 'manual' })]),
  one('its message names the other account', 4640, [spent('2026-12-24', 4000, 'a'), spent('2026-12-12', 640, 'bank', { raw_sms: 'Rs.640 debited from A/c XX4321' })]),
  one('it is on another card, whose bill adds up with it', 4640, [spent('2026-12-24', 4000, 'a'), spent('2026-12-12', 640, 'b')],
    { methods: [card('a', dec5), card('b', { ...dec5, last4: null }), bank], reminders: [DEC, jan(4640), { ...DEC, id: 'c1', payment_method_id: 'b', amount: 0 }, { ...jan(640), id: 'c2', payment_method_id: 'b' }] }),
  one('some have no account, and none is of that sum', 5000, [spent('2026-12-24', 4000, 'a'), nowhere('2026-12-12', 640), nowhere('2026-12-13', 90), nowhere('2026-12-14', 80), nowhere('2026-12-15', 70), nowhere('2026-12-16', 1500), nowhere('2027-01-06', 60)]),
  one('the limit fell by more than what was spent', 1699, [says('2026-12-10', 500, '90,000.00'), says('2026-12-15', 200, '88,801.00')]),
  one('the limit, and one more that nobody tells of', 1999, [says('2026-12-10', 500, '90000'), says('2026-12-15', 200, '88801')]),
  one('the limit leads to one that has no account', 1999, [says('2026-12-10', 500, '90000'), says('2026-12-15', 200, '88801'), nowhere('2026-12-12', 999), nowhere('2026-12-20', 999)]),
  one('a payment shows in the limit some days later', 700, [says('2026-12-19', 500, '80000'), says('2026-12-21', 100, '79900'), says('2026-12-23', 100, '89800')]),
  one('two on one day, in the order of the limit', 800, [says('2026-12-19', 300, '80000'), says('2026-12-21', 400, '79500', 'a', { created_at: at('2026-12-21', '01:00:00') }), says('2026-12-21', 100, '79900', 'a', { created_at: at('2026-12-21', '02:00:00') })]),
  one('a limit without paise', 2638.7, [says('2026-12-10', 1537.4, '90000'), says('2026-12-15', 1101.3, '88899')]),
  one('entries without a message are in the limit too', 1000, [says('2026-12-10', 500, '90000'), spent('2026-12-12', 300, 'a'), says('2026-12-15', 100, '89500'), spent('2026-12-15', 100, 'a')]),
  one('the bank raised the limit', 700, [says('2026-12-10', 500, '90000'), says('2026-12-15', 200, '139800')]),
  one('two cards with one limit', 1200, [says('2026-12-10', 500, '90000'), says('2026-12-12', 100, '89900', 'b'), says('2026-12-15', 200, '89200')], { methods: [card('a', { ...dec5, credit_limit: 100000 }), card('b', { limit_from: 'a' }), bank] }),
  one('since the last bill', 700, [says('2026-12-10', 500, '90000'), says('2026-12-15', 200, '89800'), says('2027-01-07', 100, '99700'), says('2027-01-09', 100, '98850')]),
  one('paid late: interest is likely', 4412.5, [spent('2026-12-24', 4000, 'a')], { reminders: [DEC, jan(4412.5)], rows: [paid('2026-12-28', 10000, 'a'), spent('2026-12-24', 4000, 'a')] }),
  one('paid late, but it is far more than interest', 9000, [], { rows: [paid('2026-12-28', 10000, 'a'), spent('2026-12-24', 4000, 'a')] }),
  one('paid in part: interest is likely', 10350, [], { rows: [paid('2026-12-20', 4000, 'a'), spent('2026-12-24', 4000, 'a')] }),
  one('tax on an instalment', 2090, [], { rows: [full(), spent('2026-12-08', 24000, 'a', { commitment_id: 'tv' })], commitments: [{ id: 'tv', kind: 'card_emi', name: 'TV', payee: null, payee_key: null, amount: 2000, price: 24000, every: 1, starts_on: '2027-01-05', due_day: 5,
    times: 12, times_all: 12, counts_from: null, made_on: '2026-12-08', payment_method_id: 'a', category_id: null, done_at: null, created_at: at('2026-12-08'), deleted_at: null }] }),
  one('it waits to be saved', 5000, [spent('2026-12-24', 4000, 'a')], { waiting: [{ day: '2026-12-26', direction: 'debit', amount: 700, payment_method_id: 'a' }, { day: '2026-12-27', direction: 'debit', amount: 100, payment_method_id: 'a' },
    { day: '2026-12-27', direction: 'debit', amount: 200, payment_method_id: 'bank' }, { day: '2027-01-08', direction: 'debit', amount: 200, payment_method_id: 'a' }] }),
  one('here twice', 4000, [spent('2026-12-24', 3360, 'a'), spent('2026-12-12', 640, 'a', shop('zepto')), spent('2026-12-13', 640, 'a', shop('zepto'))]),
  one('the same sum in two shops: one may have come back', 4000, [spent('2026-12-24', 3360, 'a'), spent('2026-12-12', 640, 'a', shop('zepto')), spent('2026-12-13', 640, 'a', shop('swiggy'))]),
  one('bought before the last bill, and it came back', 4000, [spent('2026-12-24', 4000, 'a')], { reminders: [DEC, jan(3201)], rows: [full(), spent('2026-11-20', 799, 'a', shop('myntra')), spent('2026-12-24', 4000, 'a')] }),
  one('it came back already', 3201, [spent('2026-12-24', 4799, 'a'), spent('2026-12-15', 799, 'a', shop('myntra')), entry('2026-12-20', 'credit', 799, 'a', 'food', shop('myntra')), spent('2026-12-28', 1, 'a')], { reminders: [DEC, jan(4001)] }),
  one('a part that only the bank account tells of', 11000, [], { rows: [spent('2026-12-24', 4000, 'a'), sent('2026-12-20', 3000)] }),
  one('the payment is on the other card', 4000, [spent('2026-12-24', 4000, 'a'), paid('2026-12-19', 2500, 'b')], { methods: [card('a', dec5), card('b', { last4: null }), bank], reminders: [DEC, jan(1500)] }),
  one('you said that it can stay', 7000, [spent('2026-12-24', 4000, 'a')], { reminders: [DEC, jan(7000, { gap_ok: 3000 })] }),
  one('it changed since', 7000, [spent('2026-12-24', 3500, 'a')], { reminders: [DEC, jan(7000, { gap_ok: 3000 })] }),
  one('the first bill', 7000, [], { reminders: [jan(7000)], rows: [spent('2026-12-05', 1, 'a'), spent('2026-12-24', 4000, 'a'), back('2026-12-26', 500, 'a'), spent('2027-01-05', 20, 'a'), spent('2027-01-06', 40, 'a')] }),
  one('nobody told of the bill before', 4800, [], { reminders: [bill('b0', 'a', 0, '2026-11-25', { billed_on: '2026-11-05', created_at: at('2026-11-06') }), jan(4800)], rows: [spent('2026-12-24', 4000, 'a')], deleted: [gone('2026-11-20', 800)] }),
  one('longer ago than a year', 7000, [spent('2026-12-24', 4000, 'a')], { today: '2028-01-06' }),
  one('more on one card, less on the other', 7000, [spent('2026-12-24', 4000, 'a'), spent('2026-12-14', 900, 'b')], { methods: [card('a', dec5), card('b', dec5), bank],
    reminders: [DEC, jan(7000), { ...DEC, id: 'c1', payment_method_id: 'b', amount: 0 }, { ...jan(400), id: 'c2', payment_method_id: 'b' }] }),
];

export const LIMIT_SMS = [
  ['Spent INR 1537 using Axis Bank Credit Card no. XX3040 on 04-12-26 at FLIPKART PA. Avl limit: INR 185911. Not you?', 185911],
  ['INR 3,499.00 spent on ICICI Bank Card XX9012 on 23-Oct-26 at AMAZON PAY IN. Avl Lmt: INR 1,23,456.00. To dispute, call 18001080', 123456],
  ['We have received payment of Rs.4,500.00 via UPI. Your available limit is Rs.55,000.50.', 55000.5],
  ['Rs 200 spent on your card. Available Credit Limit: Rs. 10,000', 10000], ['Rs 200 spent. Avl Cr Lmt Rs.99', 99], ['Avl.\nLmt INR -120.50', -120.5],
  ['Your credit limit is Rs.2,00,000', null], ['Avl bal INR 32,196.36', null], ['Set a limit of Rs 500', null], ['', null], [null, null],
];

// [saved, deleted, whether you took it back]
export const TAKEN_BACK = [['2026-12-05T10:00:00.000Z', '2026-12-05T10:00:06.000Z', true], ['2026-12-05T10:00:00.000Z', '2026-12-05T10:09:59.999Z', true], ['2026-12-05T10:00:00.000Z', '2026-12-05T10:10:00.000Z', false],
  ['2026-12-05T10:00:00.000Z', '2026-12-09T10:00:00.000Z', false], [null, '2026-12-05T10:00:00.000Z', false]];
