import { brandOf } from './brands.js';
import { firstKey } from './first.js';

export function matchPaymentMethod(p, methods) {
  const raw = p.raw.toLowerCase();
  let best = null, bestScore = 0;
  for (const m of methods) {
    if (m.deleted_at || m.archived) continue;
    let score = 0;
    if (p.last4 && m.last4 === p.last4) score += 4;
    if (p.bank && m.bank && m.bank.toLowerCase() === p.bank.toLowerCase()) score += 2;
    const word = (m.keywords || []).find(k => raw.includes(k.toLowerCase()));
    if (word) score += 3;
    // A pay later account has no number, so its name is enough. Unless the money goes there: that pays its bill
    if (word && m.pay_later && !p.merchant?.toLowerCase().includes(word.toLowerCase())) score += 1;
    if (p.instrumentType && m.type === p.instrumentType) score += 1;
    if (score > bestScore) { best = m; bestScore = score; }
  }
  if (best && bestScore >= 4) return { method: best, isNew: false };
  // "credited to your SBI Credit Card", without its number: clear enough when you have only one
  if (!p.last4 && p.bank && p.instrumentType) {
    const same = methods.filter(m => !m.deleted_at && !m.archived && m.type === p.instrumentType && m.bank?.toLowerCase() === p.bank.toLowerCase());
    if (same.length === 1) return { method: same[0], isNew: false };
  }
  // Unknown card or account: suggest a new method to save in one tap
  const label = { credit_card: 'Credit Card', debit_card: 'Debit Card', bank_account: 'Account', upi: 'UPI' }[p.instrumentType] || 'Payment';
  return { method: p.last4 || p.bank ? {
      name: `${p.bank || 'Bank'} ${label}${p.last4 ? ' ••' + p.last4 : ''}`,
      type: p.instrumentType || 'bank_account', bank: p.bank, last4: p.last4 } : null,
    isNew: true };
}

// ---- What a category is for ----

export const CASHBACK = 'Cashback', REFUNDS = 'Refunds', CARD_BILL = 'Card bill payment', PEOPLE = 'From people';
export const SALARY = 'Salary';
export const LENDING = 'Borrowed & lent';                    // what you borrow, lend, and pay or get back: neither spent nor received. Made when you first need it
export const CHARGES = 'Fees & interest';                    // what a card costs you, saved from a bill. Made when you first need it too

// Whether a category is one of those with a purpose. The starter rows carry it in `icon`, so that you can rename them.
export const hasRole = (c, role) => !!c && (c.icon === role || c.name.toLowerCase() === role.toLowerCase());

// The shorter list: where the detailed starter categories went
export const HOME_OF = {
  'Fuel': 'Transport', 'Rent': 'Bills', 'Bills & utilities': 'Bills', 'Subscriptions': 'Bills',
  'Personal care': 'Health', 'Entertainment': 'Other', 'Education': 'Other', 'Gifts': 'Other',
};
export const SHORT_LIST = ['Groceries', 'Food & dining', 'Shopping', 'Transport', 'Travel', 'Bills', 'Health', 'Other', 'Transfers',
  SALARY, PEOPLE, REFUNDS, CASHBACK, CARD_BILL];

// Sentences, so that "Rs.500 received from A. Get cashback on your next order" is not taken for cashback
const sentences = raw => raw.replace(/\s+/g, ' ').replace(/\bRs\.\s*/gi, 'Rs ').split(/[.!?]\s+/);
const says = (raw, ...all) => sentences(raw).some(s => all.every(re => re.test(s)));
const ARRIVED = /\b(?:credited|received|added|posted|earned|won)\b/i;

function moneyBackCategory(p) {
  if (p.direction !== 'credit') return null;
  if (says(p.raw, /\bcash ?back\b/i, ARRIVED, /^(?!.*\b(?:will be|get|up ?to)\b)/i)) return CASHBACK;
  if (says(p.raw, /\b(?:payment|towards)\b/i, /\b(?:received|credited)\b/i, /\bcard\b/i, /^(?!.*(?:refund|revers))/i)) return CARD_BILL;
  return null;
}

// Paid from your account: to CRED, to SBI Card, "towards credit card bill"
const CARD_COMPANY = /^(?:cred(?:[. ]club.*)?(?:@.*)?$|sbi ?cards?\b)|\bcredit ?card\b/i;
const TOWARDS_CARD = /\b(?:credit ?card|card) (?:bill|dues)\b|\bcredit ?card payment\b|\btowards (?:your )?(?:[a-z]+ ){0,3}card\b/i;
const paysCard = p => p.direction === 'debit' && p.instrumentType !== 'credit_card'
  && (CARD_COMPANY.test(p.merchant || '') || (p.instrumentType !== 'debit_card' && TOWARDS_CARD.test(p.raw.replace(/\s+/g, ' '))));

// The card or your bank tells that a card bill was paid
export const tellsOfCardBill = p => paysCard(p) || moneyBackCategory(p) === CARD_BILL;

// ---- Who the money came from ----

const COMPANY = /limited|finance|finserv|\b(?:ltd|pvt|private|llp|inc|corp(?:oration)?|company|bank|services|technologies|solutions|industries|enterprises|traders|insurance|securities|payments|india|motors|systems|software|consultancy|consulting|labs|global|group|university|college|school|hospital|foundation|trust|society|government|govt|ministry)\b/i;
const LENDER = /finance|finserv|\bloans?\b|\bcapital\b|\blending\b|\bcredit\b/i;
const SALARY_WORDS = /\b(?:salary|payroll|stipend)\b/i;
const TRANSFER = /\b(?:NEFT|RTGS|ACH|NACH|ECS)\b/i;                       // how employers pay
const isPerson = p => !!p.merchant && !COMPANY.test(p.merchant) && (!TRANSFER.test(p.raw) || p.merchant.trim().includes(' ') || p.merchant.includes('@'));

const REFUND = /refund|revers/i;

// Money in has rules of its own: that someone paid you back says nothing about what you pay them for.
// In merchant_key they have a + in front, which no name has.
export const ruleKey = (key, direction) => key && (direction === 'credit' ? '+' : '') + key;

// What you taught the app about this name, or null
export function ruleFor(p, rules, categories) {
  const keys = [...new Set([p.merchantKey, ...(p.seen?.merchants ?? []).map(firstKey)])].filter(Boolean);       // earlier versions had other names
  const find = way => keys.map(k => rules.find(r => !r.deleted_at && r.merchant_key === ruleKey(k, way))).find(Boolean) ?? null;
  const kindOf = rule => categories.find(c => c.id === rule?.category_id);
  const own = p.direction === 'credit' ? find('credit') : null;
  if (own) return own;
  const plain = find('debit'), c = kindOf(plain);
  if (!plain) return null;
  if (p.direction === 'debit') return c?.kind === 'income' ? null : plain;                // from money in, before the two were told apart
  if (REFUND.test(p.raw)) return plain;
  if (c?.kind === 'expense' || (c?.name === SALARY && (isPerson(p) || LENDER.test(p.merchant ?? '')))) return null;    // Salary was a guess for everyone
  return plain;
}

// bought: the category of the payment that this money comes back from, see purchaseOf() in js/history.js
export function suggestCategory(p, rules, categories, bought = null) {
  const byName = n => categories.find(c => !c.deleted_at && c.name === n) ?? (HOME_OF[n] ? byName(HOME_OF[n]) : null);
  const byRole = r => categories.find(c => !c.deleted_at && c.icon === r) || categories.find(c => !c.deleted_at && hasRole(c, r)) || null;
  const as = (category, source) => ({ category, source: category ? source : null });
  // Before the learned rule: cashback from Amazon Pay is not shopping
  const back = moneyBackCategory(p);
  if (back) return as(byRole(back), 'built-in');
  const same = bought && categories.find(c => !c.deleted_at && c.id === bought);
  if (same) return as(same, 'built-in');
  const rule = ruleFor(p, rules, categories);
  if (rule) return { category: categories.find(c => c.id === rule.category_id), source: 'learned' };
  if (paysCard(p)) return as(byRole(CARD_BILL), 'built-in');
  const shop = brandOf(p.merchant);
  if (shop) return as(byName(shop.category), 'built-in');
  if (p.direction !== 'credit') return as(null);
  if (REFUND.test(p.raw)) return as(byRole(REFUNDS), 'guess');
  if (SALARY_WORDS.test(p.raw)) return as(byName(SALARY), 'built-in');
  if (!p.merchant || LENDER.test(p.merchant)) return as(null);                           // a loan is not income, so you decide
  if (isPerson(p)) return as(byRole(PEOPLE), 'guess');
  return as(TRANSFER.test(p.raw) || !p.viaUpi ? byName(SALARY) : null, 'guess');
}

// Same SMS -> same text on every device, also after the parser got better. It must never change.
export function fingerprint(p) {
  const seen = p.seen ?? p;
  return [p.date, p.amount?.toFixed(2), seen.last4 || '', seen.ref || seen.merchantKey || ''].join('|');
}
