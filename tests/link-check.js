// Checks for js/filter.js and js/stats.js, in the same result shape as tests/check.js.
import { flows, paise } from '../js/accounts.js';
import { KINDS, NONE, filterOf, totalOf } from '../js/filter.js';
import { LINK_ROWS, LINK_KNOWN, MONTHS, inMonth, linkedLines } from './link-cases.js';

const all = MONTHS.map(m => linkedLines(...m));
const entry = id => LINK_ROWS.find(t => t.id === id);
const cat = id => LINK_KNOWN.categories.find(c => c.id === id);
// What the list says about the entries that it opened
const heading = l => { const rows = l.ids.map(entry), s = flows(rows, cat); return totalOf(l.filter.kind, s) ?? rows.reduce((sum, t) => sum + paise(t.amount), 0); };
const lines = all.flatMap(m => [...Object.entries(m.stats).flatMap(([what, l]) => [l].flat().map(x => [`${m.month} ${what} ${x.label}`, x])), ...m.accounts.flatMap(a => a.sums.map(x => [`${m.month} ${a.id} ${x.label}`, x]))]);

const nov = all[0].stats, find = (list, label) => { const l = list.find(x => x.label === label); return l && [l.paise, l.count ?? null, l.before ?? null, l.ids]; };
const finds = filter => inMonth(LINK_ROWS, '2026-11').filter(filterOf(filter, LINK_KNOWN)).map(t => t.id);

const cases = [
  ['every total opens entries that add up to it', lines.filter(([, l]) => heading(l) !== l.paise).map(([name]) => name), []],
  ['every total says how many entries it opens', lines.filter(([, l]) => l.count != null && l.count !== l.ids.length).map(([name]) => name), []],
  ['there are enough of them to say so', lines.length > 60, true],
  ['the shares of a chart are all of what was spent', ['byCategory', 'byMethod', 'byMerchant'].map(k => nov[k].reduce((s, l) => s + l.paise, 0) === nov.spent.paise), [true, true, true]],
  ['a deleted category is no category', find(nov.byCategory, 'No category'), [710, 2, 29, ['o', 'l7']]],
  ['a deleted account is no payment method', find(nov.byMethod, 'No method'), [2720, 2, 0, ['o', 'l2']]],
  ['entries without a merchant', find(nov.byMerchant, 'No merchant')?.[3].includes('o'), true],
  ['one shop under two names', find(nov.byMerchant, 'CHAI POINT'), [6005, 1, 0, ['h']]],
  ['a tag in capitals is the same tag, and counts once an entry', [find(nov.byTag, '#Home'), find(nov.byTag, '#HOME')], [[3030, 2, 0, ['l1', 'l2']], undefined]],
  ['the same in the month before', find(nov.byTag, '#tea'), [1010, 1, 770, ['l1']]],
  ['an account has what its debit card paid, a payment method alone has not', [finds({ account: 'hdfc' }).includes('h'), finds({ method: 'hdfc' }).includes('h')], [true, false]],
  ['search and kind together', finds({ kind: 'spent', q: 'ravi' }), ['l2']],
  ['kinds of their own', finds({ kind: 'own', account: 'hdfc' }), ['f', 'j', 'r to savings', 'l8']],
  ['every entry is of one kind', Object.values(KINDS).filter(k => k.flows.length === 1).map(k => k.flows[0]).sort(), ['bill', 'cashback', 'income', 'moved', 'people', 'refund', 'spent']],
  ['nothing in a month without entries', [all[2].stats.spent.paise, all[2].stats.byCategory, all[2].stats.parts], [0, [], []]],
  ['none is no name of a merchant', finds({ merchant: NONE }).includes('d'), false],
];

export function linkResults() {
  return cases.map(([name, got, expected]) => {
    const pass = JSON.stringify(got) === JSON.stringify(expected);
    return { name: `links: ${name}`, sms: '', got: { value: got }, diffs: pass ? [] : [{ field: 'value', expected, got }], pass };
  });
}
