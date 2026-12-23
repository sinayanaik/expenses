// Checks for js/tidy.js, in the same result shape as tests/check.js.
import { shorterList, mergedMethod, improvements, wrongRules } from '../js/tidy.js';
import { OLD_LIST, LISTS, PAIRS, ENTRIES, RULES } from './tidy-cases.js';

const plan = name => shorterList(LISTS[name]);
const moves = p => p.moves.map(m => `${m.id}>${m.to}${m.tag ? ' #' + m.tag : ''}`);
const all = plan('everything as it was');
const after = OLD_LIST.filter(c => !all.moves.some(m => m.id === c.id && m.to !== c.id)).map(c => ({ ...c, ...all.keep.find(k => k.id === c.id) }));
const better = improvements(ENTRIES, RULES, OLD_LIST);
const patch = id => better.find(x => x.entry.id === id)?.patch ?? null;

const cases = [
  ['short list: 8 for spending, and yours', after.filter(c => c.kind === 'expense').sort((a, b) => a.sort_order - b.sort_order).map(c => c.name),
    ['Groceries', 'Food & dining', 'Shopping', 'Transport', 'Travel', 'Bills', 'Health', 'Other', 'Living expenses']],
  ['short list: Bills and Other are old ones with a new name', after.filter(c => ['Bills', 'Other'].includes(c.name)).map(c => c.id), ['c-bills', 'c-entertainment']],
  ['short list: the old name stays as a tag', moves(all).slice(0, 3), ['c-fuel>c-transport #fuel', 'c-rent>c-bills #rent', 'c-subscriptions>c-bills #subscriptions']],
  ['short list: what is renamed gets a tag too', moves(all).includes('c-entertainment>c-entertainment #entertainment'), true],
  ['short list: done, there is nothing to do', shorterList(after), null],
  ['short list: nothing to do', plan('already short'), null],
  ['short list: one is enough', plan('only one to move'), { keep: [{ id: 'a', name: 'Transport', sort_order: 3 }], moves: [{ id: 'a', name: 'Fuel', to: 'a', tag: 'fuel' }] }],
  ['short list: yours stay', moves(plan('some renamed or deleted by you')).some(m => /petrol|c-fuel|c-gifts/.test(m)), false],
  ['short list: into the ones you have', moves(plan('you have an Other of your own')).filter(m => /entertain|bills/.test(m)),
    ['c-rent>c-bills #rent', 'c-bills>c-bills', 'c-subscriptions>c-bills #subscriptions', 'c-entertainment>c-other #entertainment']],
  ['merge: takes the number and the bank', (({ last4, bank, keywords, balance }) => [last4, bank, keywords, balance])(mergedMethod(...PAIRS[0])), ['2468', 'Slice', ['mini'], '1500']],
  ['merge: another number becomes keywords', mergedMethod(...PAIRS[1]).keywords, ['mini', 'hdfcbk', 'x1111', '*1111', 'a/c 1111', 'ending 1111', 'ending with 1111']],
  ['merge: default and balance come along', (({ is_default, balance, balance_at }) => [is_default, balance, balance_at])(mergedMethod(...PAIRS[1])), [true, '20', '2026-11-01T10:00:00Z']],
  ['merge: never pays from itself', mergedMethod(...PAIRS[2]).pays_from, 'savings'],
  ['improve: money from a person', patch('person in'), { merchant: 'meera9@okicici', merchant_key: 'meera9', ref_no: '612345670002', category_id: 'c-people' }],
  ['improve: money to a person is no salary', patch('person out'), { ref_no: '612345670001', category_id: null }],
  ['improve: your name and category stay', patch('named by you'), { ref_no: '612345670001' }],
  ['improve: your number stays', patch('number you typed'), null],
  ['improve: a company stays salary', 'category_id' in (patch('company') ?? {}), false],
  ['improve: a loan is not salary', patch('loan').category_id, null],
  ['improve: unless you sorted it', 'category_id' in (patch('loan you sorted') ?? {}), false],
  ['improve: a card bill', patch('card bill').category_id, 'c-bill'],
  ['improve: a category where there is none', [patch('no category yet').merchant, patch('no category yet').category_id], ['Zepto', 'c-groceries']],
  ['improve: not where you chose one', patch('category you chose'), { merchant: 'Zepto', merchant_key: 'zepto' }],
  ['improve: only entries with an SMS', [patch('by hand'), patch('deleted')], [null, null]],
  ['improve: forgets who was salary', wrongRules(better, [], RULES, OLD_LIST).map(r => r.id), ['r-meera', 'r-ravi', 'r-loan']],
  ['improve: unless you keep one as salary', wrongRules(better.slice(1), better.slice(0, 1), RULES, OLD_LIST).map(r => r.id), ['r-ravi', 'r-loan']],
];

export const tidyResults = () => cases.map(([name, got, expected]) => {
  const pass = JSON.stringify(got) === JSON.stringify(expected);
  return { name, sms: '', got: { got }, pass, diffs: pass ? [] : [{ field: 'got', expected, got }] };
});
