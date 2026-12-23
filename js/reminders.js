// Messages about money that is still to be paid: card bills, other bills, loan instalments, and autopay that is coming.
// They are kept apart from entries and never counted as spent. Whether one is paid follows from the entries, see comingUp().
// android/core/.../Reminder.kt has the same.
import { parseSms, merchantKey } from './parser/parse.js';
import { brandOf } from './parser/brands.js';
import { matchPaymentMethod } from './parser/resolve.js';
import { flowOf, paise } from './accounts.js';

// ---- Reading ------------------------------------------------------------------

const SUM = String.raw`(?:Rs\.?|INR|₹)\s*([\d,]*\d(?:\.\d{1,2})?)`;
const FIRST_SUM = new RegExp(SUM, 'i');
const TOTAL = new RegExp(String.raw`\btotal[^\d]{0,30}?` + SUM, 'i');
const MINIMUM = new RegExp(String.raw`\bmin(?:imum)?\.?\s*(?:(?:amt|amount|payment|bal|balance)\.?\s*)?(?:due|payable|payment)?\.?\s*(?:is|of|:|-|=)?\s*` + SUM, 'i');

const ADVICE = /\b(?:do not|don't|dont|never)\s+(?:ever\s+)?(?:share|disclose|reveal)\b[^.]*/gi;
const IF_PAID = /\b(?:if|in case)\b[^.]{0,30}\bpaid\b|\b(?:not|yet to be)\s+(?:yet\s+)?(?:been\s+)?(?:paid|received)\b|\balready\s+paid\b/gi;
const SOMETHING_ELSE = /\bOTP\b|one time password|\brequest(?:ed)? money\b|\bcollect request\b|\b(?:declined|unsuccessful|failed|bounced|returned|insufficient)\b|\bcould not be\b|\bnot (?:been )?(?:processed|debited)\b/i;
const DONE = 'spent|debited|credited|paid|sent|received|withdrawn|deducted|transferred|charged|refunded|reversed|deposited';
const HAPPENED = new RegExp(String.raw`(?:Rs\.?|INR|₹)\s*[\d,]+(?:\.\d{1,2})?\s+(?:(?:has|have|is|was|been)\s+){0,2}(?:${DONE})\b`
  + String.raw`|\b(?:${DONE})\s+(?:(?:by|with|for|of|via)\s+)?(?:(?:Rs\.?|INR|₹)\s*[\d,]+|[\d,]+\.\d{1,2})|\b(?:txn|transaction|purchase) of\b`, 'i');
const OFFER = /\b(?:get|win|earn|avail|enjoy|up ?to|flat|pre-?approved|eligible|apply now|hurry|last chance|limited period|coupon|voucher|discount|\d+% off)\b/i;

const TO_PAY = /\b(?:due|dues)\b(?!\s+to\b)|\boverdue\b|\bpayable\b|\blast date\b|\bunpaid\b|\bpay (?:by|before)\b/i;
const WILL_BE_TAKEN = /\b(?:will|to)\s+be\s+(?:auto[- ]?)?(?:debited|deducted|charged|collected|processed|presented|executed)\b|\bwill\s+(?:auto[- ]?)?renew|\b(?:auto[- ]?(?:pay|debit)|mandate|standing instruction)\b[^.]{0,60}\b(?:scheduled|upcoming|due)\b|\b(?:scheduled|upcoming)\b[^.]{0,60}\b(?:auto[- ]?(?:pay|debit)|mandate|payment|debit)\b/i;
const CARD = /\bcard\b/i;
const CARD_STATEMENT = /\b(?:total|min(?:imum)?)\.?\s+(?:amt|amount|due|payment|outstanding)|\bstatement\b|\bcard\s+(?:bill|dues?|outstanding)\b/i;
const CARD_DUE = /\bcard\b[^.]{0,60}?\b(?:bill|dues?|payment|outstanding)\b|\b(?:bill|dues?|payment|outstanding)\s+(?:of|for|on|towards|against)\s+(?:your\s+)?(?:[A-Za-z]+\s+){0,3}card\b/i;
const LOAN = /\b(?:EMIs?|loans?|instal?lments?)\b/i;

// "05-01-27", "2027-01-05", "5 Jan", "05Jan27", "Jan 5, 2027"
const MONTHS = 'Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec';
const DAY = String.raw`(\d{4}-\d{2}-\d{2}|\d{1,2}[\/.-]\d{1,2}[\/.-]\d{2,4}|\d{1,2}(?:st|nd|rd|th)?[\s-]?(?:${MONTHS})[a-z]*(?:[\s,'-]{0,2}\d{4}|[\s,'-]{0,2}\d{2}(?![\d:]))?|(?:${MONTHS})[a-z]*[\s-]\d{1,2}(?:st|nd|rd|th)?\b(?:,?\s*\d{4})?)`;
const ANY_DAY = new RegExp(String.raw`\b` + DAY, 'gi');
const DUE_DAY = new RegExp(String.raw`\b(?:due\s*(?:date|dt|on|by)|last\s+date|payable\s+(?:by|on|before)|pay\s+by|overdue\s+since|before|by)\b[\s:.-]*(?:(?:is|on|by)\s+)?` + DAY, 'i');
const SOON = /\b(?:due|debited|deducted|charged|collected|renew|pay)\b[^.]{0,25}?\b(?:(today|tomorrow)|(?:in|within)\s+(\d{1,2})\s+days?)\b/i;

const pad = n => String(n).padStart(2, '0');
const at = day => Date.parse(`${day}T00:00:00Z`);
const daysBetween = (a, b) => Math.round((at(b) - at(a)) / 86400000);
export const addDays = (day, n) => new Date(at(day) + n * 86400000).toISOString().slice(0, 10);

// A day without its year is the one nearest to when the message came. Null when there is no such day.
function dayIn(text, receivedOn) {
  let y, m, d, x;
  if ((x = text.match(/^(\d{4})-(\d{2})-(\d{2})$/))) [y, m, d] = x.slice(1).map(Number);
  else if ((x = text.match(/^(\d{1,2})[\/.-](\d{1,2})[\/.-](\d{2,4})$/))) [d, m, y] = x.slice(1).map(Number);
  else {
    m = MONTHS.toLowerCase().split('|').indexOf(text.match(/[A-Za-z]{3,}/)[0].slice(0, 3).toLowerCase()) + 1;
    const numbers = text.match(/\d+/g).map(Number);
    d = numbers[0]; y = numbers[1];
  }
  const iso = year => { const day = `${year}-${pad(m)}-${pad(d)}`; return !isNaN(at(day)) && new Date(at(day)).toISOString().slice(0, 10) === day ? day : null; };
  if (y != null) return iso(y < 100 ? 2000 + y : y);
  const year = Number(receivedOn.slice(0, 4));
  return [year - 1, year, year + 1].map(iso).filter(Boolean).sort((a, b) => Math.abs(daysBetween(receivedOn, a)) - Math.abs(daysBetween(receivedOn, b)))[0] ?? null;
}

// { day, sure }. Not sure: the message says "overdue", without since when
function dueDay(s, receivedOn) {
  const named = s.match(DUE_DAY);
  const days = named ? [dayIn(named[1], receivedOn)] : [...s.matchAll(ANY_DAY)].map(m => dayIn(m[1], receivedOn)).filter(Boolean);
  const day = days.find(d => d >= receivedOn) ?? days.at(-1);
  if (day) return { day, sure: true };
  const soon = s.match(SOON);
  if (soon) return { day: addDays(receivedOn, soon[2] ? Number(soon[2]) : soon[1].toLowerCase() === 'today' ? 0 : 1), sure: true };
  return /\boverdue\b/i.test(s) ? { day: receivedOn, sure: false } : null;
}

const number = m => (m ? Number(m[1].replace(/,/g, '')) : null);
function sentenceWithSum(s) {
  const i = s.search(FIRST_SUM), ends = /[.!?]\s/g;
  let start = 0, m;
  while ((m = ends.exec(s))) { if (m.index >= i + 4) return s.slice(start, m.index); if (m.index + 2 <= i) start = m.index + 2; }
  return s.slice(start);
}

// ---- Whose bill it is ----

const END = String.raw`(?=\s+(?:on|via|from|using|by|with|is|has|was|will|due|dated|mandate|e-?mandate|auto[- ]?pay|subscription|membership|bill|UMN|ref\w*|UPI|A\/c|Rs|INR|at|of|and|please|amount)\b|\s*[.,;:(₹]|\s+-|$)`;
const NOT_A_PAYEE = String.raw`(?!(?:your|the|this|rs|inr|a\/c|acct|account|mandate|e-?mandate|auto[- ]?pay|upi|payment|avoid|ensure|cancel|manage|stop|know|be|pay|policy|consumer|bill|monthly|\d)\b)`;
const TAKEN_BY = new RegExp(String.raw`\b(?:for|towards|to|merchant|biller)\s*:?\s+` + NOT_A_PAYEE + `([A-Za-z].*?)` + END, 'gi');
const WHAT = 'bill|premium|invoice|recharge|plan|subscription|membership|policy|rent|fees?|dues?|connection|payment';
const YOUR_BILL = new RegExp(String.raw`\b(?:your|ur)\s+([A-Za-z][A-Za-z0-9 .&'-]{1,40}?)\s+(?:${WHAT})\b`, 'i');
const BILL_FROM = new RegExp(String.raw`\b(?:${WHAT})\s+(?:of|for|from|towards)\s+` + NOT_A_PAYEE + `([A-Za-z].*?)` + END, 'i');
const SAYS_FIRST = /^(?:dear [a-z]+[,!]?\s+)?([A-Z][A-Za-z0-9 .&'-]{1,30}?)(?:\s*:|\s+(?:bill|premium|invoice)\b)/;
const SIGNED = /[-–]\s*([A-Za-z][A-Za-z .&]{1,25})\.?$/;
const KIND_OF_BILL = /\b(?:postpaid|prepaid|mobile|broadband|electricity|power|gas|water|internet|landline|dth|insurance|fibre|fiber|monthly|latest|current|pending|unpaid|last|month'?s?|number)\b/gi;
const LENDER = /\b(?:your|for|of|from|with)\s+((?:[A-Z][A-Za-z&]*\s+){1,3}?)(?:(?:[Hh]ome|[Pp]ersonal|[Cc]ar|[Aa]uto|[Gg]old|[Bb]usiness|[Ee]ducation|[Cc]onsumer)\s+)*(?:[Ll]oan|LOAN|EMI)\b/;
const LOAN_NUMBER = /\bloan\s*(?:a\/c|account|acct|no\.?|number)?[^\d]{0,12}?[x*]*(\d{3,})\b/i;

const tidy = name => { const n = name?.replace(/\s+/g, ' ').replace(/[\s.,;:(-]+$/, '').trim(); return n ? brandOf(n)?.name ?? n[0].toUpperCase() + n.slice(1) : null; };

function payeeOf(s, kind, p) {
  if (kind === 'card') return `${p.bank ? p.bank + ' ' : ''}Credit Card`;
  if (kind === 'loan') { const from = p.bank ?? tidy(s.match(LENDER)?.[1]) ?? tidy(s.match(SIGNED)?.[1]); return from ? `${from} loan` : 'Loan'; }
  const names = kind === 'autopay' ? [...s.matchAll(TAKEN_BY)].map(m => m[1]) : [];
  names.push(...[YOUR_BILL, BILL_FROM, SAYS_FIRST].map(re => s.match(re)?.[1]).filter(Boolean));
  for (const name of names) {
    if (brandOf(name)?.name) return brandOf(name).name;
    const own = name.replace(KIND_OF_BILL, ' ').trim();
    if (own.length > 1 && !/^(?:your|dear|upcoming|alert|reminder|total|amount)\b/i.test(own)) return tidy(own);
  }
  // "Your electricity bill": what it is, when it does not say from whom
  return tidy(s.match(SIGNED)?.[1]) ?? brandOf(s.replace(/@|amazon pay/gi, ' '))?.name ?? tidy(names.find(n => n.match(KIND_OF_BILL)));
}

// { kind, payee, payee_key, amount, min_amount, due_on, bank, last4, raw_sms, sure }, or null when the message does not ask for money later
export function readReminder(raw, receivedOn) {
  const s = raw.replace(/\s+/g, ' ').trim().replace(ADVICE, '').replace(IF_PAID, '');
  const later = WILL_BE_TAKEN.test(s);
  if (!(later || TO_PAY.test(s)) || SOMETHING_ELSE.test(s) || HAPPENED.test(s)) return null;

  const least = s.match(MINIMUM), rest = least ? s.replace(least[0], ' ') : s;
  const whole = rest.match(TOTAL) ?? rest.match(FIRST_SUM);
  const amount = number(whole), min_amount = number(least);
  if (amount === 0 || (amount == null && !min_amount)) return null;
  if (whole && /^\s*Cr\b/i.test(rest.slice(whole.index + whole[0].length))) return null;            // you paid too much
  if (!least && !rest.match(TOTAL) && OFFER.test(sentenceWithSum(s))) return null;

  const due = dueDay(s, receivedOn);
  if (!due || daysBetween(receivedOn, due.day) < -60 || daysBetween(receivedOn, due.day) > 120) return null;

  const kind = CARD.test(s) && (CARD_STATEMENT.test(s) || (!later && CARD_DUE.test(s))) ? 'card' : LOAN.test(s) ? 'loan' : later ? 'autopay' : 'bill';
  const p = parseSms(raw), payee = payeeOf(s, kind, p);
  return {
    kind, payee, payee_key: kind === 'card' ? null : merchantKey(payee), amount, min_amount: min_amount || null, due_on: due.day,
    bank: kind === 'bill' ? null : p.bank,
    last4: kind === 'bill' ? null : kind === 'loan' ? s.match(LOAN_NUMBER)?.[1].slice(-4) ?? null : p.last4?.length === 4 ? p.last4 : null,
    raw_sms: raw.trim(), sure: due.sure,
  };
}

// For a message that you say is one: as much of it as can be read
export function draftReminder(raw, receivedOn) {
  const p = parseSms(raw), due = dueDay(raw.replace(/\s+/g, ' ').trim(), receivedOn);
  return readReminder(raw, receivedOn) ?? { kind: 'bill', payee: p.merchant, payee_key: p.merchantKey, amount: p.amount, min_amount: null, due_on: due && due.day >= receivedOn ? due.day : receivedOn,
    bank: p.bank, last4: p.last4?.length === 4 ? p.last4 : null, raw_sms: raw.trim(), sure: true };
}

// ---- One bill, one reminder ----

const whoOf = r => (r.kind === 'card' || r.kind === 'loan' ? r.last4 ?? r.bank?.toLowerCase() : null) ?? r.payee_key ?? r.payee?.toLowerCase() ?? '';
// What its id is made from. Banks remind you again and again of one bill, and the shop may take two amounts on one day
export const reminderKey = r => `:due:${r.kind}|${whoOf(r)}|${r.due_on}${r.kind === 'autopay' && r.amount != null ? '|' + r.amount.toFixed(2) : ''}`;

// The one among `all` that is about the same bill, or null. Deleted ones too, so that they do not come back.
export function sameReminder(r, all) {
  const key = reminderKey(r);
  return all.find(o => reminderKey(o) === key)
    // One message has the number of the loan or card, the other one does not
    ?? ((r.kind === 'card' || r.kind === 'loan') && all.find(o => o.kind === r.kind && o.due_on === r.due_on && o.amount === r.amount && (!o.last4 || !r.last4)))
    ?? null;
}
export const alreadyAsked = (r, all) => sameReminder(r, all) || (!r.sure && all.find(o => o.kind === r.kind && whoOf(o) === whoOf(r) && Math.abs(daysBetween(o.due_on, r.due_on)) <= 35)) || null;

// What a repeated message changes in the one that is here, or null. Not what you corrected, marked as paid or removed.
export function newerWords(here, r) {
  if (here.done_at || here.deleted_at || r.amount == null || !r.sure) return null;
  if (r.amount === here.amount && r.min_amount === here.min_amount) return null;
  const read = here.raw_sms && readReminder(here.raw_sms, here.due_on);
  return read && read.amount !== here.amount ? null : { amount: r.amount, min_amount: r.min_amount, raw_sms: r.raw_sms };
}

// ---- What is still to be paid --------------------------------------------------

const EARLY = { card: 20, bill: 10, loan: 7, autopay: 1 };            // a payment counts from that many days before the due date, or from the message
const LATE = 45;                                                    // and until so many days after it. Then nobody needs to be reminded
const TAKEN = 2;                                                    // autopay that did not show up as an entry after so many days is not waited for

const localDay = at => new Date(at).toLocaleDateString('en-CA');

// The card that has this bill, or the account that the money will be taken from
export function accountOf(r, methods) {
  if (r.kind !== 'card' && r.kind !== 'autopay') return null;
  const found = matchPaymentMethod({ raw: r.raw_sms ?? '', last4: r.last4, bank: r.bank, instrumentType: r.kind === 'card' ? 'credit_card' : null }, methods);
  return found.isNew ? null : found.method;
}

// Reminders that matter today, the next one first:
// [{ reminder, account, state: 'open' | 'part' | 'paid', paid, left, overdue }]. paid and left in paise; left is null when only a minimum is known.
export function comingUp({ reminders, rows, methods, categories, today, dayOf = localDay }) {
  const list = reminders.filter(r => !r.deleted_at)
    .sort((a, b) => (a.due_on < b.due_on ? -1 : a.due_on > b.due_on ? 1 : a.id < b.id ? -1 : 1));
  const oldest = list.reduce((d, r) => (r.due_on < d ? r.due_on : d), today);
  const cat = new Map(categories.map(c => [c.id, c]));
  const near = rows.filter(t => t.occurred_on >= addDays(oldest, -LATE)).map(t => ({ t, flow: flowOf(t, cat.get(t.category_id)), day: t.occurred_on, sum: paise(t.amount) }));
  const used = new Set();                                           // one payment ticks off one bill
  const from = r => { const came = r.created_at ? dayOf(r.created_at) : r.due_on, early = addDays(r.due_on, -EARLY[r.kind]); return came < early ? came : early; };
  // The next bill of a card, or of a shop, has in it what was left of this one
  const next = r => (r.kind === 'card' || r.kind === 'bill') && list.find(o => o.kind === r.kind && o.due_on > r.due_on && whoOf(o) === whoOf(r));

  return list.map(r => {
    const account = accountOf(r, methods);
    const total = r.amount == null ? null : paise(r.amount), least = r.min_amount == null ? null : paise(r.min_amount);
    const first = from(r), until = next(r) ? addDays(from(next(r)), -1) : addDays(r.due_on, LATE);
    const could = near.filter(e => !used.has(e.t.id) && e.day >= first && e.day <= until);
    const out = could.filter(e => e.t.direction === 'debit');
    let by;
    if (r.done_at) by = [];
    else if (r.kind === 'card') {
      by = account ? could.filter(e => e.t.direction === 'credit' && e.flow === 'bill' && e.t.payment_method_id === account.id) : [];
      const sent = out.find(e => e.flow === 'bill' && (e.sum === total || e.sum === least));       // the bank account's side of it
      if (sent && sent.sum > by.reduce((s, e) => s + e.sum, 0)) by = [sent];
    } else {
      const named = out.filter(e => e.t.merchant_key && e.t.merchant_key === r.payee_key);
      const exact = named.find(e => e.sum === total)
        ?? out.find(e => e.sum === total && e.flow !== 'bill' && Math.abs(daysBetween(r.due_on, e.day)) <= (r.kind === 'autopay' ? TAKEN : 7));
      by = exact ? [exact] : r.kind === 'bill' ? named : [];
    }
    for (const e of by) used.add(e.t.id);
    const paid = by.reduce((s, e) => s + e.sum, 0);
    const state = r.done_at || (paid > 0 && paid >= (total ?? least)) ? 'paid' : paid > 0 ? 'part' : 'open';
    return { reminder: r, account, state, paid, left: state === 'paid' ? 0 : total == null ? null : total - paid, overdue: state !== 'paid' && r.kind !== 'autopay' && r.due_on < today };
  }).filter(c => {
    const r = c.reminder, late = daysBetween(r.due_on, today);
    if (late > (r.kind === 'autopay' ? TAKEN : LATE)) return false;
    return c.state === 'paid' || !next(r);
  });
}

export const titleOf = c => c.account && c.reminder.kind === 'card' ? c.account.name
  : (c.reminder.payee ?? (c.reminder.kind === 'autopay' ? 'Autopay' : 'Bill')) + (c.reminder.last4 && ['card', 'loan'].includes(c.reminder.kind) ? ` ••${c.reminder.last4}` : '');
