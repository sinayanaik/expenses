// Checks for js/accounts.js and js/csv.js, in the same result shape as tests/check.js.
import { flowOf, overview, billCycle, refundsOf } from '../js/accounts.js';
import { toCsv } from '../js/csv.js';
import { TODAY, MONTH, CATEGORIES, METHODS, ROWS, CYCLES, SAID_METHODS, SAID_ROWS, REFUND_ROWS, dayInIndia } from './money-cases.js';

const cat = id => CATEGORIES.find(c => c.id === id);
const seen = overview({ methods: METHODS, categories: CATEGORIES, rows: ROWS, month: MONTH, today: TODAY, dayOf: dayInIndia });
const acc = id => seen.accounts.find(a => a.account.id === id);
const bySms = overview({ methods: SAID_METHODS, categories: CATEGORIES, rows: SAID_ROWS, month: MONTH, today: TODAY, dayOf: dayInIndia });
const state = id => (a => [a.balance, a.said])(bySms.accounts.find(a => a.account.id === id));
const refunds = refundsOf(REFUND_ROWS, cat);
const csv = toCsv({ rows: ROWS, categories: CATEGORIES, methods: METHODS });
const line = text => csv.split('\r\n').find(l => l.includes(text));

const cases = [
  ['what each entry is', ROWS.map(t => flowOf(t, cat(t.category_id))),
    ['spent', 'spent', 'spent', 'cashback', 'refund', 'bill', 'bill', 'spent', 'income', 'moved', 'moved', 'refund', 'spent', 'income', 'spent', 'people']],
  ['savings: what you entered, then everything later, also from its debit card', acc('hdfc').balance, 5000050 - 20020 - 450000 - 6005 + 8200000 - 50000 + 60000],
  ['card: what you owe goes up with spending, down with refunds, cashback and bills', acc('card').balance, 120000 + 100200 - 5000 - 79900 - 450000],
  ['card: what is left of the limit', acc('card').left, 6000000 - acc('card').balance],
  ['card: spent since the last bill', acc('card').cycle, { from: '2026-11-01', bill: '2026-11-30', spent: 100200 }],
  ['a card you paid too much on', acc('over').balance, -20000],
  ['no balance entered, no balance shown', [acc('cash').balance, acc('upi').balance], [null, null]],
  ['a debit card is part of its account', acc('debit'), undefined],
  ['an archived account without entries this month is left out', acc('old'), undefined],
  ['totals', [seen.have, seen.owe], [acc('hdfc').balance, acc('card').balance - 20000]],
  ['the month of an account', acc('hdfc').month,
    { spent: 36035, income: 8200000, people: 60000, refund: 0, cashback: 0, billIn: 0, billOut: 450000, movedIn: 0, movedOut: 50000, in: 8260000, out: 536035 }],
  ['balance from an SMS, and what came after it', state('sms'), [800050 + 5000 - 100000, '2026-11-02']],
  ['balance: the SMS is newer than yours', state('later'), [-2025 + 100000, '2026-11-02']],
  ['balance: yours is newer than the SMS', state('mine'), [77700 - 7700, null]],
  ['balance: never for a card', state('said-card'), [null, null]],
  ['refunds: by payment number, in parts', [refunds.back.get('trip'), refunds.purchase.get('part')?.id, refunds.purchase.get('rest')?.id], [800000, 'trip', 'trip']],
  ['refunds: the same amount from the same shop, once each', ['shirt back', 'other back', 'no more'].map(id => refunds.purchase.get(id)?.id ?? null), ['shirt again', 'shirt', null]],
  ['refunds: not of something long ago, later, or your own transfer', ['from croma', 'before it', 'from hdfc'].filter(id => refunds.purchase.has(id)), []],
  ['bill cycles', CYCLES.map(([d, t]) => { const c = billCycle(d, t); return `${c.from} ${c.bill}`; }),
    ['2026-10-16 2026-11-15', '2026-11-16 2026-12-15', '2026-11-01 2026-11-30', '2026-11-01 2026-11-30', '2026-12-01 2026-12-31',
     '2027-01-31 2027-02-28', '2027-03-01 2027-03-30', '2025-12-02 2026-01-01', '2026-12-02 2027-01-01', '2028-01-30 2028-02-29']],
  ['csv: tells Excel that it is UTF-8', csv.charCodeAt(0), 0xfeff],
  ['csv: one line for each entry', csv.split('\r\n').length, ROWS.length + 2],
  ['csv: no line break inside a cell', /[^\r]\n|\r[^\n]/.test(csv), false],
  ['csv: quotes, commas and notes on one line', line('Tea'), '2026-11-02,Spent,1002.00,,"Tea, ""hot""",Shopping,SBI Credit Card,Credit card,a; b,two lines,,By hand,'],
  ['csv: a formula from an SMS is only text', line('HYPERLINK'), `2026-11-03,Cashback,,50.00,"'=HYPERLINK(""http://x"")",Rewards,SBI Credit Card,Credit card,,,,SMS,Rs.50.00 cashback credited to your card ₹`],
  ['csv: Hindi and emoji stay, half an emoji goes', line('MYNTRA'), '2026-11-03,Refund,,799.00,MYNTRA,Shopping,SBI Credit Card,Credit card,,,,SMS,आपके खाते में ₹799 😀'],
  ['csv: no dots in the account, and a reference that stays readable', line('CRED'), '2026-11-04,Card bill,4500.00,,CRED Club,Card bill payment,HDFC Account 4321,Bank account,,,Ref 529812345678,SMS,'],
  ['csv: only some days, without messages', toCsv({ rows: ROWS, categories: CATEGORIES, methods: METHODS, from: '2026-10-01', to: '2026-10-31', messages: false }),
    '\ufeffDate,Type,Money out,Money in,Merchant,Category,Account,Account type,Tags,Notes,Reference,Added from\r\n2026-10-31,Spent,0.29,,Last cycle,,SBI Credit Card,Credit card,,,,SMS\r\n'],
];

export function moneyResults() {
  return cases.map(([name, got, expected]) => {
    const pass = JSON.stringify(got) === JSON.stringify(expected);
    return { name: `money: ${name}`, sms: '', got: { value: got }, diffs: pass ? [] : [{ field: 'value', expected, got }], pass };
  });
}
