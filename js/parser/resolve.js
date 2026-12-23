export const DEFAULT_MERCHANTS = {              // keyword -> category name (longest match wins)
  'Groceries':        ['zepto', 'blinkit', 'bigbasket', 'swiggy instamart', 'instamart', 'dmart', 'jiomart'],
  'Food & dining':    ['swiggy', 'zomato', 'dominos', 'mcdonald', 'starbucks', 'kfc', 'eatsure'],
  'Shopping':         ['amazon', 'flipkart', 'myntra', 'ajio', 'meesho', 'nykaa', 'croma'],
  'Transport':        ['uber', 'ola', 'rapido', 'irctc', 'dmrc', 'metro', 'fastag'],
  'Fuel':             ['indian oil', 'iocl', 'hpcl', 'bpcl', 'shell'],
  'Bills & utilities':['airtel', 'jio', 'bses', 'tata power', 'act fibernet', 'electricity'],
  'Subscriptions':    ['netflix', 'spotify', 'hotstar', 'prime video', 'youtube'],
  'Health':           ['apollo', 'pharmeasy', '1mg', 'netmeds'],
  'Travel':           ['makemytrip', 'goibibo', 'indigo', 'air india', 'oyo', 'airbnb'],
};

const KEYWORDS = Object.entries(DEFAULT_MERCHANTS)
  .flatMap(([cat, words]) => words.map(w => [w, cat]))
  .sort((a, b) => b[0].length - a[0].length);

export function matchPaymentMethod(p, methods) {
  const raw = p.raw.toLowerCase();
  let best = null, bestScore = 0;
  for (const m of methods) {
    if (m.deleted_at || m.archived) continue;
    let score = 0;
    if (p.last4 && m.last4 === p.last4) score += 4;
    if (p.bank && m.bank && m.bank.toLowerCase() === p.bank.toLowerCase()) score += 2;
    if ((m.keywords || []).some(k => raw.includes(k.toLowerCase()))) score += 3;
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

// ---- Money that is neither shopping nor income ----

export const CASHBACK = 'Cashback', REFUNDS = 'Refunds', CARD_BILL = 'Card bill payment';

// Whether a category is one of those three. The starter rows carry it in `icon`, so that you can rename them.
export const hasRole = (c, role) => !!c && (c.icon === role || c.name.toLowerCase() === role.toLowerCase());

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

export function suggestCategory(p, rules, categories) {
  const byName = n => categories.find(c => !c.deleted_at && c.name === n) || null;
  const byRole = r => categories.find(c => !c.deleted_at && c.icon === r) || categories.find(c => !c.deleted_at && hasRole(c, r)) || null;
  // Before the learned rule: cashback from Amazon Pay is not shopping
  const back = moneyBackCategory(p);
  if (back) { const category = byRole(back); return { category, source: category ? 'built-in' : null }; }
  const rule = p.merchantKey && rules.find(r => !r.deleted_at && r.merchant_key === p.merchantKey);
  if (rule) return { category: categories.find(c => c.id === rule.category_id), source: 'learned' };
  if (paysCard(p)) { const category = byRole(CARD_BILL); return { category, source: category ? 'built-in' : null }; }
  const m = (p.merchant || '').toLowerCase();
  const hit = KEYWORDS.find(([w]) => m.includes(w));
  if (hit) return { category: byName(hit[1]), source: 'built-in' };
  if (p.direction === 'credit') return { category: /refund|revers/i.test(p.raw) ? byRole(REFUNDS) : byName('Salary'), source: 'guess' };
  return { category: null, source: null };
}

// Same SMS -> same text on every device, also after the parser got better. It must never change.
export function fingerprint(p) {
  const seen = p.seen ?? p;
  return [p.date, p.amount?.toFixed(2), seen.last4 || '', p.ref || seen.merchantKey || ''].join('|');
}
