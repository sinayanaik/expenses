// What an entry means for your money, and what each account has or owes.
// Pure functions, no DOM or database. android/core/.../Accounts.kt has the same, and golden.json compares the two.
// Sums are whole paise, so they never pick up rounding errors.
import { hasRole, CASHBACK, REFUNDS, CARD_BILL, PEOPLE } from './parser/resolve.js';
import { balanceIn, paymentNumber } from './parser/parse.js';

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

const newestFirst = (a, b) => (a.occurred_on < b.occurred_on ? 1 : a.occurred_on > b.occurred_on ? -1 : Date.parse(b.created_at) - Date.parse(a.created_at));
// On the day itself, the start already has the entries that were there
const after = (t, start) => t.occurred_on > start.day || (t.occurred_on === start.day && Date.parse(t.created_at) > start.at);

// Where counting starts: { paise, day, at, said }. What you entered, or what the bank said later in an SMS ("Avl bal"):
// `said` is then the entry of that SMS. Only for bank accounts: the cards of one bank can share a limit.
export function startOf(account, rows, dayOf = localDay) {
  const entered = account.balance == null || !account.balance_at || !sideOf(account) ? null
    : { paise: paise(account.balance), day: dayOf(account.balance_at), at: Date.parse(account.balance_at), said: null };
  if (account.type !== 'bank_account') return entered;
  for (const t of [...rows].sort(newestFirst)) {
    if (entered && !after(t, entered)) break;
    const balance = balanceIn(t.raw_sms);
    if (balance != null) return { paise: Math.round(balance * 100), day: t.occurred_on, at: Date.parse(t.created_at), said: t };
  }
  return entered;
}

// What it has, or for a credit card what you owe, now: the start, and everything after that.
// Null as long as neither you nor the bank said. `rows` are the entries of this account. Below zero on a card: you paid too much.
export function balanceOf(account, rows, dayOf = localDay, start = startOf(account, rows, dayOf)) {
  if (!start) return null;
  const came = rows.filter(t => after(t, start)).reduce((s, t) => s + (t.direction === 'credit' ? 1 : -1) * paise(t.amount), 0);
  return start.paise + (sideOf(account) === 'owe' ? -came : came);
}

// ---- Refunds -------------------------------------------------------------------

const DAYS_BACK = 120;                                              // that long after a purchase, the same amount from the same shop is its refund
const daysBetween = (a, b) => (Date.parse(b) - Date.parse(a)) / 86400000;

// Which refund belongs to which purchase: { back: Map(purchase id -> paise that came back), purchase: Map(refund id -> the purchase) }.
// UPI refunds have the number of their payment. Without one it is the newest purchase of the same amount at the same shop.
export function refundsOf(rows, categoryOf) {
  const back = new Map(), purchase = new Map(), oldestFirst = (a, b) => -newestFirst(a, b);
  const flow = new Map(rows.map(t => [t, flowOf(t, categoryOf(t.category_id))]));
  const refunds = rows.filter(t => flow.get(t) === 'refund').sort(oldestFirst);
  if (!refunds.length) return { back, purchase };
  const bought = rows.filter(t => flow.get(t) === 'spent').sort(newestFirst);
  const numbers = new Map(), shops = Object.groupBy(bought, t => `${paise(t.amount)}|${t.merchant_key}`);
  for (const t of bought) { const n = paymentNumber(t.ref_no, t.raw_sms); if (n) numbers.set(n, t); }
  for (const r of refunds) {
    const same = numbers.get(paymentNumber(r.ref_no, r.raw_sms));
    const p = same && same.occurred_on <= r.occurred_on ? same
      : r.merchant_key && shops[`${paise(r.amount)}|${r.merchant_key}`]?.find(t => !back.has(t.id) && t.occurred_on <= r.occurred_on && daysBetween(t.occurred_on, r.occurred_on) <= DAYS_BACK);
    if (!p) continue;
    purchase.set(r.id, p);
    back.set(p.id, (back.get(p.id) ?? 0) + paise(r.amount));
  }
  return { back, purchase };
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
// { have, owe, accounts: [{ account, side, balance, said, entries, month, left, cycle }] }; have and owe are null when no balance
// is known, and `said` is the day of the SMS that a balance comes from.
// cards: from cardsOf(), which knows their bills. Then both screens say the same. promised: what you owe besides cards, from its totals.
export function overview({ methods, categories, rows, month, today, dayOf, cards = [], promised = null }) {
  const live = methods.filter(m => !m.deleted_at);
  const cat = new Map(categories.map(c => [c.id, c]));
  const accounts = live.filter(m => accountOf(m, live).id === m.id).map(account => {
    const own = entriesOf(account, live, rows), card = cards.find(c => c.card.id === account.id);
    const start = startOf(account, own, dayOf), balance = card ? card.owed : balanceOf(account, own, dayOf, start);
    const cycle = sideOf(account) === 'owe' && account.bill_day ? billCycle(account.bill_day, today) : null;
    if (cycle) cycle.spent = flows(own.filter(t => t.occurred_on >= cycle.from && t.occurred_on <= cycle.bill), id => cat.get(id)).spent;
    return { account, side: sideOf(account), balance, said: start?.said?.occurred_on ?? null, entries: own,
      month: flows(own.filter(t => t.occurred_on.startsWith(month)), id => cat.get(id)),
      left: card ? card.left : sideOf(account) === 'owe' && account.credit_limit != null && balance != null ? paise(account.credit_limit) - balance : null, cycle };
  }).filter(a => !a.account.archived || a.entries.some(t => t.occurred_on.startsWith(month)));
  const total = side => {
    const known = accounts.filter(a => a.side === side && !a.account.archived).map(a => { const card = cards.find(c => c.card.id === a.account.id); return card ? card.counts : a.balance; }).filter(n => n != null);
    return known.length ? known.reduce((s, n) => s + n, 0) : null;
  };
  const onCards = total('owe');
  return { have: total('have'), owe: onCards == null && promised == null ? null : (onCards ?? 0) + (promised ?? 0), accounts };
}
