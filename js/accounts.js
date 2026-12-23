// What an entry means for your money, and what each account has or owes.
// Pure functions, no DOM or database. android/core/.../Accounts.kt has the same, and golden.json compares the two.
// Sums are whole paise, so they never pick up rounding errors.
import { hasRole, CASHBACK, REFUNDS, CARD_BILL, PEOPLE } from './parser/resolve.js';

export const paise = amount => Math.round(Number(amount || 0) * 100);

export const FLOW_LABEL = { spent: 'Spent', income: 'Income', people: 'From people', refund: 'Refund', cashback: 'Cashback', bill: 'Card bill', moved: 'Transfer' };

// spent, income, people (what others sent you: money in, but no income), refund, cashback, bill (paying a credit card) or moved (between your own accounts).
// A credit in a spending category is a refund: money back from a shop.
export function flowOf(t, category) {
  if (hasRole(category, CARD_BILL)) return 'bill';
  if (category?.kind === 'transfer') return 'moved';
  if (t.direction === 'debit') return 'spent';
  if (hasRole(category, CASHBACK)) return 'cashback';
  if (hasRole(category, PEOPLE)) return 'people';
  if (hasRole(category, REFUNDS) || category?.kind === 'expense') return 'refund';
  return 'income';
}

// { spent, income, people, refund, cashback, billIn, billOut, movedIn, movedOut, in, out }
export function flows(rows, categoryOf) {
  const sum = { spent: 0, income: 0, people: 0, refund: 0, cashback: 0, billIn: 0, billOut: 0, movedIn: 0, movedOut: 0, in: 0, out: 0 };
  for (const t of rows) {
    const flow = flowOf(t, categoryOf(t.category_id)), way = t.direction === 'credit' ? 'In' : 'Out', p = paise(t.amount);
    sum[flow === 'bill' || flow === 'moved' ? flow + way : flow] += p;
    sum[way.toLowerCase()] += p;
  }
  return sum;
}

// ---- Accounts ------------------------------------------------------------------

// Money you have, money you owe, or neither: a debit card or UPI only spends what another account has
export const sideOf = m => m.type === 'credit_card' ? 'owe' : ['bank_account', 'wallet', 'cash'].includes(m.type) ? 'have' : null;
export const canPayFrom = m => m.type === 'debit_card' || m.type === 'upi';
export const canBePaidFrom = m => m.type === 'bank_account' || m.type === 'credit_card';

// The account whose money a payment method spends: itself, unless you said that it pays from another one
export function accountOf(method, methods) {
  if (!method || !canPayFrom(method) || !method.pays_from) return method ?? null;
  return methods.find(m => m.id === method.pays_from && !m.deleted_at && canBePaidFrom(m)) ?? method;
}

// Entries of an account: its own, and those of what pays from it
export function entriesOf(account, methods, rows) {
  const ids = new Set(methods.filter(m => !m.deleted_at && accountOf(m, methods).id === account.id).map(m => m.id));
  return rows.filter(t => ids.has(t.payment_method_id));
}

const localDay = iso => new Date(iso).toLocaleDateString('en-CA');

// What it has, or for a credit card what you owe, now: what you entered, and everything after that.
// Null until you enter a balance. `rows` are the entries of this account. Below zero on a card: you paid too much.
export function balanceOf(account, rows, dayOf = localDay) {
  if (account.balance == null || !account.balance_at || !sideOf(account)) return null;
  const day = dayOf(account.balance_at), at = Date.parse(account.balance_at);
  // On the day itself, what you entered already has the entries that were there
  const later = rows.filter(t => t.occurred_on > day || (t.occurred_on === day && Date.parse(t.created_at) > at));
  const came = later.reduce((s, t) => s + (t.direction === 'credit' ? 1 : -1) * paise(t.amount), 0);
  return paise(account.balance) + (sideOf(account) === 'owe' ? -came : came);
}

// The days that the next bill of a card covers: { from, bill }. The bill is made at the end of `billDay`, or of the last day of a shorter month.
export function billCycle(billDay, today) {
  const [y, m, d] = today.split('-').map(Number);
  const on = shift => {
    const last = new Date(Date.UTC(y, m + shift, 0)).getUTCDate();          // days in that month
    return new Date(Date.UTC(y, m - 1 + shift, Math.min(billDay, last)));
  };
  const text = date => date.toISOString().slice(0, 10);
  const next = Number(text(on(0)).slice(8)) >= d ? 0 : 1;
  const from = on(next - 1);
  from.setUTCDate(from.getUTCDate() + 1);
  return { from: text(from), bill: text(on(next)) };
}

// Everything the Accounts screen shows. rows: entries that are not deleted; month: 'YYYY-MM'.
// { have, owe, accounts: [{ account, side, balance, entries, month, left, cycle }] }; have and owe are null when no balance is known
export function overview({ methods, categories, rows, month, today, dayOf }) {
  const live = methods.filter(m => !m.deleted_at);
  const cat = new Map(categories.map(c => [c.id, c]));
  const accounts = live.filter(m => accountOf(m, live).id === m.id).map(account => {
    const own = entriesOf(account, live, rows);
    const balance = balanceOf(account, own, dayOf);
    const cycle = sideOf(account) === 'owe' && account.bill_day ? billCycle(account.bill_day, today) : null;
    if (cycle) cycle.spent = flows(own.filter(t => t.occurred_on >= cycle.from && t.occurred_on <= cycle.bill), id => cat.get(id)).spent;
    return { account, side: sideOf(account), balance, entries: own,
      month: flows(own.filter(t => t.occurred_on.startsWith(month)), id => cat.get(id)),
      left: sideOf(account) === 'owe' && account.credit_limit != null && balance != null ? paise(account.credit_limit) - balance : null, cycle };
  }).filter(a => !a.account.archived || a.entries.some(t => t.occurred_on.startsWith(month)));
  const total = side => {
    const known = accounts.filter(a => a.side === side && a.balance != null && !a.account.archived);
    return known.length ? known.reduce((s, a) => s + a.balance, 0) : null;
  };
  return { have: total('have'), owe: total('owe'), accounts };
}
