// Checks for js/gaps.js, in the same result shape as tests/check.js. The answers are worked out by hand.
import { limitIn } from '../js/parser/parse.js';
import { takenBack } from '../js/gaps.js';
import { GAP_CASES, LIMIT_SMS, TAKEN_BACK } from './gap-cases.js';
import { cardAnswers } from './card-cases.js';

const seen = new Map(GAP_CASES.map(c => [c.name, cardAnswers(c)])), cases = new Map(GAP_CASES.map(c => [c.name, c]));
const of = name => { const a = seen.get(name); if (!a) throw new Error(`No case "${name}"`); return a.cards.find(c => c.id === 'a'); };
const all = name => { const c = cases.get(name); return [...c.rows, ...(c.deleted ?? [])]; };
const row = (name, id) => (t => t && [t.occurred_on, t.amount])(all(name).find(t => t.id === id));
// The gap of the last bill: how much, what is left without a reason, and the reasons with the entry or the days that they name
const gap = name => (g => g && [g.paise, g.rest, ...g.reasons.map(r => [r.type, r.paise, ...(r.t ? row(name, r.t) : r.from ? [r.from, r.to] : r.count ? [r.count] : [r.why])])])(of(name).bills[0].gap);

const list = [
  ['nothing is off', [gap('every entry is there'), gap('less than a rupee is rounding'), seen.get('every entry is there').totals.gaps], [null, null, 0]],
  ['the last purchase is in the next bill: no gap, and you owe it', (c => [c.bills[0].gap, c.bills[0].check.later, c.bills[0].check.expected, c.owed, c.since.earlier])(of('bought on the bill day, and in the next bill')), [null, 50000, 400000, 450000, 50000]],
  ['the next bill has it, and adds up', (c => [c.bills.map(b => b.gap), c.bills[0].check.earlier, c.bills[0].check.sums.spent, c.owed])(of('and then the next bill adds up too')), [[null, null, null], 50000, 30000, 80000]],
  ['the last three days, without the payment', (c => [c.bills[0].gap, c.bills[0].check.later, c.owed])(of('all purchases of the last three days')), [null, 60000, 395000 + 60000]],
  ['the day before those is a gap', gap('four days before is not the last days'), [-50000, 0, ['refund', -50000, '2027-01-02', 500]]],
  ['a payment that comes with the next bill', (c => [c.bills[0].gap, c.bills[0].check.later, c.owed])(of('a payment that comes with the next bill')), [null, -100000, 300000]],
  ['only how much', gap('nobody knows what is missing'), [300000, 300000]],
  ['on the card and in all', [of('nobody knows what is missing').missing, (t => [t.missing, t.extra, t.gaps])(seen.get('nobody knows what is missing').totals)], [300000, [300000, 0, 1]]],
  ['deleted', gap('you deleted it'), [64000, 0, ['deleted', 64000, '2026-12-22', 640]]],
  ['deleted for a good reason', gap('you deleted it because it was there twice'), [64000, 64000]],
  ['without an account', gap('it has no account'), [64000, 0, ['elsewhere', 64000, '2026-12-12', 640]]],
  ['on another account', gap('it is on another account, that you chose yourself'), [64000, 0, ['elsewhere', 64000, '2026-12-12', 640]]],
  ['its message names the other account', gap('its message names the other account'), [64000, 64000]],
  ['the other card needs it', gap('it is on another card, whose bill adds up with it'), [64000, 64000]],
  ['without an account, but not of that sum: three at most', gap('some have no account, and none is of that sum'), [100000, 100000, ['nowhere', 7000, '2026-12-15', 70], ['nowhere', 8000, '2026-12-14', 80], ['nowhere', 9000, '2026-12-13', 90]]],
  ['the limit tells the days', gap('the limit fell by more than what was spent'), [99900, 0, ['limit', 99900, '2026-12-10', '2026-12-15']]],
  ['the limit, and the rest', gap('the limit, and one more that nobody tells of'), [129900, 30000, ['limit', 99900, '2026-12-10', '2026-12-15']]],
  ['the limit names the right one of two', gap('the limit leads to one that has no account'), [129900, 30000, ['elsewhere', 99900, '2026-12-12', 999]]],
  ['the limit has everything', ['a payment shows in the limit some days later', 'two on one day, in the order of the limit', 'a limit without paise', 'entries without a message are in the limit too', 'the bank raised the limit'].map(n => [gap(n), of(n).jumps]), Array(5).fill([null, []])],
  ['one limit for two cards: it may be of either', gap('two cards with one limit'), [50000, 0, ['limit', 50000, '2026-12-12', '2026-12-15']]],
  ['before the next bill comes', [gap('since the last bill'), of('since the last bill').jumps], [null, [{ paise: 75000, from: '2027-01-07', to: '2027-01-09' }]]],
  ['interest after a late payment', gap('paid late: interest is likely'), [41250, 0, ['charges', 41250, 'late']]],
  ['too much for interest', gap('paid late, but it is far more than interest'), [500000, 500000]],
  ['interest after a part', gap('paid in part: interest is likely'), [35000, 0, ['charges', 35000, 'part']]],
  ['tax on an instalment', gap('tax on an instalment'), [9000, 0, ['charges', 9000, 'emi']]],
  ['waiting', gap('it waits to be saved'), [100000, 20000, ['waiting', 80000, 2]]],
  ['twice', (g => [g[0], g[1], g[2], row('here twice', of('here twice').bills[0].gap.reasons[0].other)])(gap('here twice')), [-64000, 0, ['twice', -64000, '2026-12-13', 640], ['2026-12-12', 640]]],
  ['two shops', gap('the same sum in two shops: one may have come back'), [-64000, 0, ['refund', -64000, '2026-12-13', 640]]],
  ['a refund of something older', gap('bought before the last bill, and it came back'), [-79900, 0, ['refund', -79900, '2026-11-20', 799]]],
  ['a refund that is there', gap('it came back already'), [-79900, 0]],
  ['the bank account paid it', gap('a part that only the bank account tells of'), [-300000, 0, ['sent', -300000, '2026-12-20', 3000]]],
  ['paid on the other card', gap('the payment is on the other card'), [-250000, 0, ['elsewhere', -250000, '2026-12-19', 2500]]],
  ['left as it is', (n => [gap(n), of(n).bills[0].gap.ok, of(n).missing, seen.get(n).totals.gaps])('you said that it can stay'), [[300000, 300000], true, 0, 0]],
  ['not the same any more', (n => [gap(n), of(n).bills[0].gap.ok, of(n).missing])('it changed since'), [[350000, 350000], false, 350000]],
  ['the first bill', (b => [b.gap, b.check, b.first])(of('the first bill').bills[0]), [null, null, { from: '2026-12-06', paise: 352000, count: 3 }]],
  ['since the last bill that somebody told of', (n => [gap(n), of(n).bills[0].gap.from, of(n).bills[1].estimated])('nobody told of the bill before'), [[80000, 0, ['deleted', 80000, '2026-11-20', 800]], '2026-11-06', true]],
  ['longer ago than a year', (n => [of(n).bills.find(b => b.gap).gap.paise, of(n).missing])('longer ago than a year'), [300000, 0]],
  ['too much on one never hides what is missing on the other', (t => [t.missing, t.extra, t.gaps])(seen.get('more on one card, less on the other').totals), [300000, 50000, 2]],
  ['taken back is not deleted', TAKEN_BACK.map(([created_at, deleted_at]) => takenBack({ created_at, deleted_at })), TAKEN_BACK.map(([, , yes]) => yes)],
  ['what is left of the limit', LIMIT_SMS.map(([sms]) => limitIn(sms)), LIMIT_SMS.map(([, limit]) => limit)],
];

export function gapResults() {
  return list.map(([name, got, want]) => {
    const pass = JSON.stringify(got) === JSON.stringify(want);
    return { name: `gaps: ${name}`, sms: '', got: { answer: got }, pass, diffs: pass ? [] : [{ field: 'answer', expected: want, got }] };
  });
}
