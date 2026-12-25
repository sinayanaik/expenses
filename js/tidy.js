// Tidying up what is there: a shorter list of categories, two accounts that are one, and saved entries that this
// version reads better than the one that saved them. Pure functions, no DOM or database.
// android/core/.../Tidy.kt has the same, and golden.json compares the two.
import { parseSms, merchantKey } from './parser/parse.js';
import { suggestCategory, hasRole, HOME_OF, SHORT_LIST, CASHBACK, CARD_BILL, SALARY } from './parser/resolve.js';

const live = rows => rows.filter(r => !r.deleted_at);

// ---- Fewer categories ----------------------------------------------------------------

// Which categories go into which, or null when there is nothing to do:
//   { keep: [{ id, name, sort_order }],       what stays but gets another name or place in the list
//     moves: [{ id, name, to, tag }] }        what goes into another one. Its entries get its old name as a tag.
// Only starter categories that still have their first name. Yours are left alone.
export function shorterList(categories) {
  const all = live(categories).filter(c => c.kind === 'expense');
  const named = name => all.find(c => c.name === name);
  if (!Object.keys(HOME_OF).some(named)) return null;
  const names = new Map(), moves = [];
  for (const target of new Set(Object.values(HOME_OF))) {
    const parts = Object.keys(HOME_OF).filter(n => HOME_OF[n] === target).map(named).filter(Boolean);
    // One of them is renamed rather than replaced, so that its id stays what it is on your other devices
    if (!parts.length) continue;
    const there = all.find(c => c.name.toLowerCase() === target.toLowerCase());
    const home = there ?? parts.find(c => c.name === FIRST_OF[target]) ?? parts[0];
    if (!there) names.set(home.id, target);
    for (const c of parts) {
      const tag = c.name === FIRST_OF.Bills ? null : c.name.toLowerCase();              // Bills says the same
      if (c !== home || tag) moves.push({ id: c.id, name: c.name, to: home.id, tag });
    }
  }
  const gone = new Set(moves.filter(m => m.id !== m.to).map(m => m.id));
  const keep = live(categories).filter(c => !gone.has(c.id)).flatMap(c => {
    const name = names.get(c.id) ?? c.name, at = SHORT_LIST.indexOf(name), sort_order = at < 0 ? c.sort_order : at;
    return name === c.name && sort_order === c.sort_order ? [] : [{ id: c.id, name, sort_order }];
  });
  return { keep, moves };
}

// The old category that is renamed: new devices make Bills and Other with its id (js/seed.js)
export const FIRST_OF = { 'Bills': 'Bills & utilities', 'Other': 'Entertainment' };

// ---- Two accounts that are one -------------------------------------------------------

const hasDue = m => m.due_day != null || m.due_after != null;
// The account that one of them refers to, but not each other
const other = (into, from, column) => [into[column], from[column]].find(id => id && id !== into.id && id !== from.id) ?? null;

// `into`, with what only `from` knows. Its next SMS is then recognised.
export function mergedMethod(from, into) {
  const twoNumbers = from.last4 && into.last4 && from.last4 !== into.last4;
  const extra = twoNumbers ? ['x', '*', 'a/c ', 'ending ', 'ending with '].map(before => before + from.last4) : [];
  const hasBalance = into.balance != null || from.balance == null;
  return {
    last4: into.last4 ?? from.last4 ?? null, bank: into.bank ?? from.bank ?? null,
    keywords: [...new Set([...(into.keywords ?? []), ...(from.keywords ?? []), ...extra])],
    is_default: !!(into.is_default || from.is_default),
    balance: (hasBalance ? into : from).balance ?? null, balance_at: (hasBalance ? into : from).balance_at ?? null,
    credit_limit: into.credit_limit ?? from.credit_limit ?? null, bill_day: into.bill_day ?? from.bill_day ?? null,
    // A due day or a number of days after the bill, whichever one of them has: never one of each
    due_day: (hasDue(into) ? into : from).due_day ?? null, due_after: (hasDue(into) ? into : from).due_after ?? null,
    pays_from: other(into, from, 'pays_from'), limit_from: other(into, from, 'limit_from'),
  };
}

// ---- Entries that can be read better now ---------------------------------------------

// What would be different in this entry: { merchant?, merchant_key?, ref_no?, category_id? }, or null.
// Only where it still has what an earlier version read or guessed. What you typed or chose stays.
export function betterEntry(t, rules, categories) {
  if (!t.raw_sms || t.deleted_at) return null;
  const p = parseSms(t.raw_sms), patch = {};
  const asRead = p.seen.merchants.some(m => (m ?? null) === (t.merchant ?? null));
  if (asRead && (p.merchant ?? null) !== (t.merchant ?? null)) Object.assign(patch, { merchant: p.merchant, merchant_key: p.merchantKey });
  if (p.ref && p.ref !== t.ref_no && (!t.ref_no || t.ref_no === p.seen.ref)) patch.ref_no = p.ref;

  const now = live(categories).find(c => c.id === t.category_id) ?? null;
  const merchant = 'merchant' in patch ? patch.merchant : t.merchant;
  const { category } = suggestCategory({ ...p, direction: t.direction, merchant, merchantKey: merchantKey(merchant) }, rules, categories);
  // Salary was the guess for all money in, and a card named after a shop was taken for the shop
  const guessed = !now || now.name === SALARY || ('merchant' in patch && [CASHBACK, CARD_BILL].some(role => hasRole(category, role)));
  if (guessed && (category?.id ?? null) !== (now?.id ?? null)) patch.category_id = category?.id ?? null;
  return Object.keys(patch).length ? patch : null;
}

export const improvements = (rows, rules, categories) =>
  live(rows).map(entry => ({ entry, patch: betterEntry(entry, rules, categories) })).filter(x => x.patch);

// The rules that said Salary for someone who is not, once these improvements are made. If you keep one of their
// entries as Salary, the rule stays too.
export function wrongRules(made, left, rules, categories) {
  const salary = live(categories).filter(c => c.name === SALARY).map(c => c.id);
  const names = list => list.filter(x => 'category_id' in x.patch && salary.includes(x.entry.category_id)).map(x => x.entry.merchant_key);
  const keep = names(left);
  return live(rules).filter(r => salary.includes(r.category_id) && names(made).includes(r.merchant_key) && !keep.includes(r.merchant_key));
}
