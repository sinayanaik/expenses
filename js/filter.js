// Which entries the list shows. A total that you tap opens the list with the filter it was added up with.
// Pure functions, no DOM or database. android/core/.../Filter.kt has the same, and golden.json compares the two.
import { flowOf, accountOf } from './accounts.js';

export const NONE = '(none)';                // in place of a category, a payment method, a merchant: entries that have none

// What a total is made of, and what to say about it. both: it goes out of one account and into another, so there is no one sum
export const KINDS = {
  spent: { label: 'Spent', flows: ['spent'], note: 'Card bills and transfers between your own accounts are not counted.' },
  received: { label: 'Received', flows: ['income', 'people', 'refund', 'cashback'], note: 'Income, money from people, refunds and cashback.' },
  income: { label: 'Income', flows: ['income'], note: 'Without refunds, cashback and what people sent you.' },
  people: { label: 'From people', flows: ['people'], note: 'What others sent you. It is no income.' },
  refund: { label: 'Refunds', flows: ['refund'], note: 'Money back from a shop: money that came in under Refunds, or under something you spend on.' },
  cashback: { label: 'Cashback', flows: ['cashback'], note: 'Money that came in under Cashback.' },
  net: { label: 'Spent after refunds and cashback', flows: ['spent', 'refund', 'cashback'], note: 'What you spent, less the refunds and cashback in the same time.' },
  bill: { label: 'Card bills', flows: ['bill'], both: true, note: 'Not counted as spent, because the purchases on the card are.' },
  moved: { label: 'Transfers', flows: ['moved'], both: true, note: 'Between your own accounts, and what you borrowed or lent. Neither spent nor received.' },
  own: { label: 'Card bills and transfers', flows: ['bill', 'moved'], both: true, note: 'Between your own accounts, and what you borrowed or lent. Neither spent nor received.' },
};

// The sum of a kind in what flows() gives, in paise. Null for one that goes both ways
export const totalOf = (kind, s) => ({ spent: s.spent, received: s.income + s.people + s.refund + s.cashback, income: s.income, people: s.people, refund: s.refund,
  cashback: s.cashback, net: s.spent - s.refund - s.cashback })[kind] ?? null;

// '' means all. method is one payment method alone, account is one with everything that takes money from it
export const ALL = { q: '', kind: '', category: '', method: '', direction: '', account: '', merchant: '', tag: '' };

export const merchantOf = t => t.merchant_key || t.merchant || null;

// Gives a function that says whether an entry belongs. categories, methods: those that are not deleted.
// A category or method that was deleted since counts as none, as it does in the sums.
export function filterOf(filter, { categories, methods }) {
  const f = { ...ALL, ...filter }, q = f.q.trim().toLowerCase();
  const cat = new Map(categories.map(c => [c.id, c])), pm = new Map(methods.map(m => [m.id, m]));
  const own = f.account && new Set(methods.filter(m => accountOf(m, methods).id === f.account).map(m => m.id));
  const is = (wanted, value) => !wanted || (value ?? NONE) === wanted;
  return t => {
    const c = cat.get(t.category_id), m = pm.get(t.payment_method_id);
    return (!f.kind || KINDS[f.kind].flows.includes(flowOf(t, c)))
      && is(f.category, c?.id) && is(f.method, m?.id) && is(f.merchant, merchantOf(t)) && is(f.direction, t.direction)
      && (!own || own.has(t.payment_method_id))
      && (!f.tag || (t.tags || []).some(x => x.toLowerCase() === f.tag.toLowerCase()))
      && (!q || [t.merchant, t.notes, c?.name, m?.name, ...(t.tags || [])].some(s => s && s.toLowerCase().includes(q)));
  };
}
