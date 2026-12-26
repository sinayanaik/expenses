import { brandOf } from './brands.js';
import { firstKey, firstReading } from './first.js';

const BANKS = [
  ['SBI', /\bSBI\b|sbicard|State Bank/i],
  ['HDFC', /\bHDFC\b/i],
  ['ICICI', /\bICICI\b/i],
  ['Axis', /\bAxis\b/i],
  ['Kotak', /\bKotak\b/i],
  ['IDFC', /\bIDFC\b/i],
  ['Yes Bank', /\bYes ?Bank\b/i],
  ['PNB', /\bPNB\b|Punjab National/i],
  ['BoB', /\bBank of Baroda\b|\bBoB\b/i],
  ['AU', /\bAU Bank\b|AU Small Finance/i],
  ['OneCard', /\bOneCard\b/i],
  ['IndusInd', /\bIndus ?Ind\b/i],
  ['Federal Bank', /\bFederal Bank\b/i],
  ['RBL', /\bRBL\b/i],
  ['Canara', /\bCanara\b/i],
  ['Union Bank', /\bUnion Bank\b/i],
  ['Indian Bank', /\bIndian Bank\b/i],
  ['IOB', /\bIndian Overseas\b|\bIOB\b/i],
  ['IDBI', /\bIDBI\b/i],
  ['Bank of India', /\bBank of India\b/i],
  ['Central Bank', /\bCentral Bank\b/i],
  ['UCO', /\bUCO\b/i],
  ['Bandhan', /\bBandhan\b/i],
  ['HSBC', /\bHSBC\b/i],
  ['Standard Chartered', /\bStandard Chartered\b/i],
  ['DBS', /\bDBS\b/i],
  ['American Express', /\bAmerican Express\b|\bAMEX\b/i],
  ['slice', /\bslice\s+(?:a\/c|account|bank|sfb|small finance)|-\s*slice\b/i],      // a slice of something is not a bank
];

const MONTHS = { jan:1, feb:2, mar:3, apr:4, may:5, jun:6, jul:7, aug:8, sep:9, oct:10, nov:11, dec:12 };

const NOT_A_TXN = /\b(OTP|one time password|is due|due date|statement|min(?:imum)? amt|available (?:credit )?limit is|will be debited|request(?:ed)? money|collect request)\b/i;
const CREDIT_WORDS = /\b(credited|received|refund(?:ed)?|reversed|reversal|cashback|deposited)\b/i;
const DEBIT_WORDS  = /\b(spent|debited|paid|withdrawn|purchase|sent|used|txn of|transaction of|charged)\b/i;

// "Payment of Rs.4,500 received on your card. Your available limit is Rs.55,000": a payment, although it ends like an alert
const CARD_PAID = /\bpayment\b.*\b(?:received|credited)\b|\breceived\b.*\bpayment\b/i;
const LIMIT_LEFT = /\bavailable (?:credit )?limit is\b/gi;
export const looksLikeAlert = s => NOT_A_TXN.test(CARD_PAID.test(s) ? s.replace(LIMIT_LEFT, '') : s);

// "Refund of Rs.799 for your purchase", "Rs.50 cashback": money that comes back, whatever else the SMS mentions
const MONEY_BACK = /\b(?:refund|cash ?back|reversal)\s+(?:amount\s+)?(?:of\s+)?(?:Rs\.?|INR|₹)\s*[\d,]|(?:Rs\.?|INR|₹)\s*[\d,]+(?:\.\d{1,2})?\s+(?:(?:has|have|is|was|been|as)\s+){0,2}(?:refund|cash ?back|reversed)/i;
const ANY_SUM = /(?:Rs\.?|INR|₹)\s*[\d,]*\d/i;

// Only when it is the first amount: "Rs.500 paid to X. Cashback of Rs.10 received" is a payment of 500
function isMoneyBack(s) {
  const m = s.match(MONEY_BACK);
  return !!m && s.search(ANY_SUM) >= m.index;
}

const pad = n => String(n).padStart(2, '0');
const fullYear = y => (y.length === 2 ? 2000 + Number(y) : Number(y));

function parseDate(s) {
  let m = s.match(/\b(\d{1,2})[\/\-.](\d{1,2})[\/\-.](\d{2,4})\b/);          // 26/10/26, 26-10-2026
  if (m) return `${fullYear(m[3])}-${pad(m[2])}-${pad(m[1])}`;
  m = s.match(/\b(\d{4})-(\d{2})-(\d{2})\b/);                               // 2026-10-26
  if (m) return `${m[1]}-${m[2]}-${m[3]}`;
  for (const d of s.matchAll(/\b(\d{1,2})[\s\-]?([A-Za-z]{3})[a-z]*[\s\-,]*(\d{2,4})?\b/g)) { // 26-Oct-26, 24Oct26
    const mon = MONTHS[d[2].toLowerCase()];
    if (mon) return `${d[3] ? fullYear(d[3]) : new Date().getFullYear()}-${pad(mon)}-${pad(d[1])}`;
  }
  return null;
}

function parseAmount(s) {
  const m = s.match(/(?:Rs\.?|INR|₹)\s*([\d,]+(?:\.\d{1,2})?)/i)
         || s.match(/\b(?:debited|credited|spent|paid|sent)\s+(?:by|with|for|of)?\s*([\d,]+\.\d{1,2})\b/i); // "debited by 120.00"
  return m ? Number(m[1].replace(/,/g, '')) : null;
}

function parseInstrument(s) {
  // Credit / debit card ending 1046, Card XX1046, card no. ****1046
  let m = s.match(/(credit|debit)?\s*card[^\d]{0,25}?(?:ending(?: with)?|no\.?|x+|\*+)\s*[x*]*\s*(\d{4})\b/i);
  if (m) return { type: (m[1] || 'credit').toLowerCase() === 'debit' ? 'debit_card' : 'credit_card', last4: m[2] };
  // A/c XX1234, A/C no. *1234, account ending 1234
  m = s.match(/(?:a\/c|acct|account)[^\d]{0,15}?[x*]*\s*(\d{3,6})\b/i);
  if (m) return { type: 'bank_account', last4: m[1].slice(-4) };
  m = s.match(/\byour\s+(?:[a-z]+\s+){0,3}(credit|debit)\s+card\b/i);           // "credited to your SBI Credit Card", no number
  if (m) return { type: `${m[1].toLowerCase()}_card`, last4: null };
  if (/\bupi\b|VPA/i.test(s)) return { type: 'upi', last4: null };
  return { type: null, last4: null };
}

// A payment that says which account it left: that one is yours, and a card named after it is what was paid
const FROM_ACCOUNT = /\bfrom\s+(?:your\s+)?([^.;]{0,30}?)\s*(?:a\/c|acct|account)[^\d]{0,15}?[x*]*\s*(\d{3,6})\b/i;

// Banks end with what to do when it was not you. The numbers and links there are never the shop.
const HELP = /\b(?:not (?:done by )?(?:you|u)\b|if (?:this was )?not (?:you|u|done)\b|(?:trxn|txn|transaction)\.? not done|to (?:dispute|report|block)\b|sms block\b|report at\b|call (?:us )?(?:on |at )?\+?\d{6,}|(?:never|do not|don't) share)/i;
const withoutHelp = s => { const at = s.search(HELP); return at > 20 ? s.slice(0, at) : s; };

// "MYNTRA has been credited to your ICICI Bank Card" -> "MYNTRA". "your SBI Credit Card" is not a merchant.
const AFTER_NAME = /\s+(?:has|have|is|was)\s+(?:been\s+)?(?:credited|debited|refunded|reversed|processed|received)\b.*$/i;
const NUMBER_AFTER = /\s*\((?:UPI|Ref|IMPS|NEFT|VPA)\b[^)]*\)?\s*$/i;            // "ASHA RAO (UPI Ref: 5123…)"
const DATE_AFTER = /\s+\d{1,2}[\/.-]\d{1,2}[\/.-]\d{2,4}$/;                      // "AIRTEL 20/12/26 Ref …"
const GATEWAY = /^(?:IND|PTM|RAZ|PYU|CCA|BIL|PAY)\*(?=[A-Z])/i;                  // "IND*AMAZON"
const OWN = /^(?:your|my|a\/c|acct|account)\b/i;
const OWN_NUMBER = /\b(?:a\/c|acct|account)\b\W{0,3}[x*]*\d{3,6}\b/i;                    // "refunded to HDFC Bank A/c XX4321"
const NOT_A_NAME = /^(?!.*\d{10})[\d\s:.,\/-]*(?:IST|hrs|am|pm)?$/i;             // "17:36:19 IST"
function cleanName(name) {
  if (OWN.test(name)) return null;
  const n = name.replace(AFTER_NAME, '').replace(NUMBER_AFTER, '').replace(DATE_AFTER, '')
    .replace(/^VPA[\s:]+/i, '').replace(/^\*+/, '').replace(GATEWAY, '').replace(/[\s.,;:(-]+$/, '');
  return NOT_A_NAME.test(n) ? null : n;
}

// "UPI/P2M/612345678999/BLINKIT/HDFC" -> "BLINKIT", "ACH/LIC OF INDIA/77" -> "LIC OF INDIA"
const NOT_THE_NAME = /^(?:UPI|P2[AMP]|ACH|NACH|ECS|NEFT|IMPS|RTGS|DR|CR|[\s.,:*-]*|[A-Z]{0,6}\d+)$/i;
const fromParts = info => info.split('/').find(part => !NOT_THE_NAME.test(part.trim())) ?? info;

const END = String.raw`(?=\s+(?:on|via|from|using|towards|to (?:your|a\/c)|ref\w*|UPI|Avl|Txn|has|is|was|credited|debited)\b|\.\s|\.?$)`;
const TO = new RegExp(String.raw`\b(?:trf to|to)\s+(?!VPA\b)(.+?)` + END, 'i');       // paid to SWIGGY on ...
const FROM = new RegExp(String.raw`\bfrom\s+(?!(?:your|a\/c)\b)(.+?)` + END, 'i');    // from RAHUL KUMAR.
const BY = /\bby\s+VPA\s+(\S+?)(?:\s|$)/i;                                                // refunded by VPA zomato@icici
const INFO = /\bInfo[:\s]+(.+?)(?:\.|$)/i;                                             // Info: UPI/BLINKIT/...
const NAMES = [
  /\bfor\s+UPI[-\/]\d{9,}[-\/](.+?)(?=\.(?:\s|$)|\s+(?:on|to)\b|$)/i,                   // for UPI-612345678999-Youtube.
  /\b(?:NEFT|RTGS|IMPS)\/[A-Z0-9]+\/(.+?)(?=[.\/]|\s+(?:on|via|ref|credited|debited)\b|$)/i,  // NEFT/CITIN00612345678/ACME
  /\b(?:NEFT|RTGS|IMPS)\s*-\s*([A-Z].*?)\s*-\s*\d{6,}/i,                                 // IMPS -ACMELIMITED- 612345678999
  /\bat\s+(?:www\.)?(.+?)\s+on\s+\d/i,               // ... at ZEPTO on 26/10/26
  /\bat\s+(?:www\.)?(.+?)(?:\.|\s+Avl|\s+Txn|\s+Ref|$)/i,  // ... at AMAZON. Avl Lmt
  /\bon\s+\d{1,2}-[A-Z]{3}-\d{2,4}\s+on\s+(.+?)(?:\.(?:\s|$)|\s+Avl|$)/i,   // ... on 04-Nov-26 on IND*AMAZON. Avl Limit
  /\b(?:to|trf to)\s+VPA\s+(\S+?)(?:\s|$)/i,         // to VPA zomato@icici
  /;\s*([A-Z][A-Za-z0-9 .&'-]{1,40}?)\s+credited/,   // ...; ZOMATO LTD credited
];

// The first name that is somebody else's
function parseMerchant(s, direction) {
  for (const p of [...NAMES, INFO, ...(direction === 'credit' ? [FROM, BY, TO] : [TO, FROM])]) {
    const m = s.match(p);
    const name = m && cleanName((p === INFO ? fromParts(m[1]) : m[1]).replace(/\s+/g, ' ').trim());
    if (name && direction === 'credit' && OWN_NUMBER.test(name)) continue;
    if (name) return brandOf(name)?.name ?? name;
  }
  return null;
}

// Stable key for learned rules: "AMAZON PAY IN" -> "amazon pay", "MAKEMYTRIPINDIAPAYU" -> "makemytrip"
export const merchantKey = name => firstKey(brandOf(name)?.name ?? name);

// Every transfer has a number, and not every bank writes "Ref" before it
const UPI_NUMBER = /\bUPI\b[^A-Za-z0-9]{0,3}(?:P2[AMP]\W)?(\d{12})\b(?!@)/i;
const BANK_NUMBER = /\b(?:NEFT|RTGS|IMPS)\b\W{0,3}(?:[A-Z ]+-\s*)?([A-Z]{0,6}\d{9,20})\b/i;
const refIn = (s, first) => /\d/.test(first ?? '') ? first : (s.match(UPI_NUMBER) ?? s.match(BANK_NUMBER))?.[1] ?? null;

// The number that belongs to one payment only, or null. After "Ref" there can also be a plain word, a short number or a helpline.
// Some banks write it without "Ref": "UPI/P2M/612345678999/BLINKIT". Not a phone number, as in "UPI to 919876543210@ybl".
export function paymentNumber(ref, raw) {
  const r = ref?.toUpperCase();
  if (r && r.replace(/[^0-9]/g, '').length >= 8 && !/^18[06]0/.test(r)) return r;
  return raw?.match(/\bUPI\b.{0,12}?\b(?!91[6-9])([0-9]{12})\b(?!@)/i)?.[1] ?? null;
}

// "Avl bal INR 32,196.36": what the account has after this payment. A card's "Avl limit" is something else.
const BALANCE = /\b(?:avl|avail(?:able)?|a\/c|acct?|clr|closing|current|updated|net|total)\.?\s*bal(?:ance)?\.?\s*(?:is|:|-)?\s*(?:Rs\.?|INR|₹)\s*(-?[\d,]*\d(?:\.\d{1,2})?)/i;
export function balanceIn(raw) {
  const m = /bal/i.test(raw ?? '') && raw.replace(/\s+/g, ' ').match(BALANCE);
  return m ? Number(m[1].replace(/,/g, '')) : null;
}

// "Avl Lmt: INR 1,23,456.00", "Your available limit is Rs.55,000.00": what is left of a card's limit after this payment. Not the whole limit.
const LIMIT = /\b(?:avl|avail(?:able)?|avbl|remaining)\.?\s*(?:(?:credit|cr|card|spend)\.?\s*)?(?:limit|lmt)\.?\s*(?:is|:|-|=)?\s*(?:now\s+)?(?:Rs\.?|INR|₹)\s*(-?[\d,]*\d(?:\.\d{1,2})?)/i;
export function limitIn(raw) {
  const m = /limit|lmt/i.test(raw ?? '') && raw.replace(/\s+/g, ' ').match(LIMIT);
  return m ? Number(m[1].replace(/,/g, '')) : null;
}

const bankIn = text => BANKS.find(([, re]) => re.test(text))?.[0] ?? null;
// The bank just before "card" or "a/c": "HDFC Bank Debit Card XX3344 at SBI CARDS" is a card of HDFC
function bankOf(s) {
  for (const m of s.matchAll(/\b(?:card|a\/c|acct?|account)\b/gi)) {
    const bank = bankIn(s.slice(Math.max(0, m.index - 30), m.index).split(/[.;:!?]/).pop());
    if (bank) return bank;
  }
  return bankIn(s.match(/-\s*[A-Za-z .]{2,25}$/)?.[0] ?? '') ?? bankIn(s);               // signed "- slice", or named anywhere
}

export function parseSms(raw) {
  const s = raw.replace(/\s+/g, ' ').trim();
  const amount = parseAmount(s);
  const warnings = [];
  if (amount == null) warnings.push('No amount found');
  if (looksLikeAlert(s)) warnings.push('Looks like an alert, not a transaction');

  const words = CREDIT_WORDS.test(s) && !DEBIT_WORDS.test(s) ? 'credit' : 'debit';
  const direction = isMoneyBack(s) ? 'credit' : words;
  const named = parseInstrument(s);
  const from = direction === 'debit' && named.type !== 'debit_card' ? s.match(FROM_ACCOUNT) : null;
  const instrument = from ? { type: 'bank_account', last4: from[2].slice(-4) } : named;
  const bank = (from && bankIn(from[1])) ?? bankOf(s);
  const merchant = parseMerchant(withoutHelp(s), direction);
  const first = firstReading(s, words, direction);

  return {
    amount, direction,
    date: parseDate(s) || new Date().toLocaleDateString('en-CA'),   // local YYYY-MM-DD
    bank, instrumentType: instrument.type, last4: instrument.last4,
    viaUpi: /\bupi\b|VPA/i.test(s),
    merchant, merchantKey: merchantKey(merchant), ref: refIn(s, first.ref),
    balance: instrument.type === 'credit_card' ? null : balanceIn(s),
    warnings, raw: raw.trim(),
    // As earlier versions read it: for fingerprint(), which decides the row id, and to find entries that can be improved
    seen: { last4: named.last4, ...first },
  };
}

// A paste of several SMS -> array of messages
export function splitMessages(text) {
  return text.split(/\n\s*\n|(?=(?:Rs\.?|INR|₹)\s*[\d,]+(?:\.\d{1,2})?\s+(?:spent|debited|credited))/i)
             .map(t => t.trim()).filter(t => t.length > 20);
}
