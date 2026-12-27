// What you have promised to pay besides card bills: rent and other fixed payments, loans, purchases on EMI, and money borrowed or lent.
// A commitment says how much and when. Which months are paid follows from the entries, as for the bills in js/cards.js, which calls this.
// Pure functions, sums in whole paise. android/core/.../Commitments.kt has the same, and golden.json compares the two.
import { paise } from './accounts.js';
import { addDays, daysBetween, SAME_BILL } from './reminders.js';

export const KINDS = {
  fixed: { label: 'Fixed payment', group: 'Fixed payments' }, loan: { label: 'Loan or EMI', group: 'Loans and EMIs' },
  card_emi: { label: 'Card purchase on EMI', group: 'Card purchases on EMI' }, borrowed: { label: 'Money you borrowed', group: 'You borrowed' }, lent: { label: 'Money you lent', group: 'Others owe you' },
};
export const isRegular = c => c.kind === 'fixed' || c.kind === 'loan';                 // paid again and again, straight from your account
export const isPersonal = c => c.kind === 'borrowed' || c.kind === 'lent';

const EARLY = { fixed: 10, loan: 7 };                               // a payment that you did not link counts from that many days before the due date, or from the message
const NEAR = 7;                                                     // the right amount without the right name counts so many days before or after it
const NEARLY = 0.9;                                                 // ₹2,950 to the maid instead of ₹3,000 is that month's
const SAME_MONTH = 15;                                              // what is kept about one month belongs to the due date at most so far away
const MOST = 600;                                                   // fifty years of months
const SOON = 10;                                                    // it is to be paid now from that many days before the due date

// The first day on which something that is due then is among what is to be paid now
export const soonFrom = due => addDays(due, -SOON);

// ---- The days --------------------------------------------------------------------

// `day` in the month of `date`, or `shift` months later. A shorter month ends earlier.
export function inMonth(date, day, shift = 0) {
  const [y, m] = date.split('-').map(Number), last = new Date(Date.UTC(y, m + shift, 0)).getUTCDate();
  return new Date(Date.UTC(y, m - 1 + shift, Math.min(day, last))).toISOString().slice(0, 10);
}

// The due date number `i` of a commitment, the first one is 0
const dueDate = (c, i, day = c.due_day ?? Number(c.starts_on.slice(8))) => inMonth(c.starts_on, day, i * (c.every || 1));

// ---- Which months are paid ----------------------------------------------------------

// { states, joined, used }
// states: one for each commitment that is not deleted, but not card_emi: see emiOf(). In paise:
//   { commitment, dues (the oldest first), due (the oldest that is to be paid now), next (the first one after those), left, counts, timesLeft, finished, overdue, payments }
//     dues are bills as in cardsOf(), with `commitment`, `day`: when the schedule has it, and `stored`: whether there is a row for that month.   counts: what it adds to what you owe, or are owed
// joined: the reminders that are about one of these months, so they are no bills of their own.   used: the entries that paid one of them
export function commitmentsOf({ commitments, reminders, rows, today, dayOf, isCardBill }) {
  const live = commitments.filter(c => !c.deleted_at), ids = new Set(live.map(c => c.id));
  const joined = new Set(reminders.filter(r => r.commitment_id)), used = new Set(), states = [];
  const told = reminders.filter(r => !r.commitment_id && r.kind !== 'card');
  // An entry that pays someone else's bill by its name is not taken for a month that only has the same amount
  const names = new Set([...live, ...reminders.filter(r => !r.deleted_at)].map(x => x.payee_key).filter(Boolean));
  const entries = rows.map(t => ({ t, day: t.occurred_on, at: Date.parse(t.created_at), sum: paise(t.amount), of: ids.has(t.commitment_id) ? t.commitment_id : null }))
    .sort((a, b) => (a.day !== b.day ? (a.day < b.day ? -1 : 1) : a.at !== b.at ? a.at - b.at : a.t.id < b.t.id ? -1 : 1));

  const order = live.filter(c => c.kind !== 'card_emi').sort((a, b) => (a.starts_on ?? '') < (b.starts_on ?? '') ? -1 : (a.starts_on ?? '') > (b.starts_on ?? '') ? 1 : a.id < b.id ? -1 : 1);
  for (const c of order) {
    const own = entries.filter(e => e.of === c.id);
    for (const e of own) used.add(e.t.id);
    states.push(isPersonal(c) ? personal(c, own, today) : regular(c, own));
  }
  return { states, joined, used };

  function regular(c, own) {
    const from = c.counts_from && { day: dayOf(c.counts_from), at: Date.parse(c.counts_from) };
    const counted = e => !from || e.day > from.day || e.at > from.at;
    const links = own.filter(e => e.t.direction === 'debit' && counted(e)).map(e => ({ ...e, rest: e.sum }));
    const mine = reminders.filter(r => r.commitment_id === c.id), wanted = paise(c.amount);
    // Once the bank's name for it is known, only that counts
    const known = !!c.payee_key && entries.some(e => e.t.source === 'sms' && e.t.merchant_key === c.payee_key);
    const dues = [];
    let next = null;
    for (let i = 0; c.starts_on && !c.done_at && i < Math.min(c.times ?? MOST, MOST); i++) {
      const b = month(i);
      if (!b.now && b.state !== 'paid' && !b.skipped) { next = b; break; }
      dues.push(b);
    }
    const open = dues.filter(b => b.state !== 'paid' && !b.skipped), gone = dues.length - open.length;
    const timesLeft = c.done_at ? 0 : c.times == null ? null : Math.max(0, c.times - gone);
    const still = open.reduce((s, b) => s + b.left, 0);
    // Of a loan all that is still to come, as far as you said how often. Of anything else the months that are open.
    // What you owe is never without the next one: when no month is open, that one counts.
    const left = timesLeft == null ? still : still + (timesLeft - open.length) * wanted - (next?.paid ?? 0);
    return { commitment: c, dues: dues.filter(b => !b.skipped), due: open[0] ?? null, next, left, counts: c.kind === 'loan' && timesLeft != null ? left : open.length ? still : next?.left ?? 0,
      timesLeft, finished: timesLeft === 0, overdue: open.some(b => b.overdue), payments: own.map(e => e.t) };

    function month(i) {
      const day = dueDate(c, i), until = addDays(dueDate(c, i + 1), -EARLY[c.kind] - 1);
      const own = mine.filter(r => Math.abs(daysBetween(r.due_on, day)) <= SAME_MONTH && !dues.some(b => b.reminder.id === r.id));
      const sms = told.filter(r => !joined.has(r) && Math.abs(daysBetween(r.due_on, day)) <= SAME_BILL && about(r));
      for (const r of sms) joined.add(r);
      const row = own.find(r => !r.deleted_at) ?? own[0] ?? sms.find(r => !r.deleted_at) ?? sms[0] ?? null;
      const due = row?.due_on ?? day, message = !!row && (!!row.raw_sms || !row.commitment_id);        // the phone can be set not to keep the text of messages
      const b = { reminder: { min_amount: null, billed_on: null, bank: null, last4: null, raw_sms: null, done_at: null, created_at: null, deleted_at: null, ...row,
        id: row?.id ?? `due|${c.id}|${day}`, kind: c.kind === 'loan' ? 'loan' : 'bill', payee: c.name, payee_key: c.payee_key ?? null, amount: row?.amount ?? c.amount, due_on: due, commitment_id: c.id, payment_method_id: null },
        commitment: c, day, account: null, card: null, stored: !!row, skipped: !!row?.deleted_at, made: null, due, least: null, estimated: false, interest: false, check: null };
      b.total = paise(b.reminder.amount);
      b.now = today >= soonFrom(due) || (message && !row.deleted_at);                       // it is to be paid now from some days before, or from when a message told of it
      const by = [];
      let paid = 0;
      const take = (e, sum) => { by.push({ e, sum }); paid += sum; };
      if (!b.skipped && !b.reminder.done_at) {
        for (const e of links) {
          if (!e.rest || paid >= b.total) continue;
          const sum = Math.min(e.rest, b.total - paid);
          // A little more than a month is not a part of the next one: ₹15,500 with the water is one rent
          if (e.rest < e.sum && e.sum > b.total && e.rest * 2 < b.total) { e.rest = 0; continue; }
          e.rest -= sum;
          take(e, sum);
        }
        if (paid < b.total) {
          const early = addDays(due, -EARLY[c.kind]), came = message && row.created_at ? dayOf(row.created_at) : early, since = came < early ? came : early;
          const free = entries.filter(e => e.t.direction === 'debit' && !e.of && !used.has(e.t.id) && counted(e) && e.day >= since);
          const named = free.filter(e => c.payee_key && e.t.merchant_key === c.payee_key), rest = b.total - paid;
          const exact = named.find(e => e.sum === rest)
            ?? (known ? null : free.find(e => e.sum === rest && !names.has(e.t.merchant_key) && !isCardBill(e.t) && Math.abs(daysBetween(due, e.day)) <= NEAR));
          for (const e of exact ? [exact] : c.kind === 'fixed' ? named.filter(e => e.day <= until) : []) { used.add(e.t.id); take(e, e.sum); }
        }
      }
      b.payments = by.map(x => x.e.t);
      b.paid = paid;
      const enough = by.some(x => x.e.of) ? b.total : Math.ceil(b.total * NEARLY);
      b.state = b.reminder.done_at || (paid > 0 && paid >= enough) ? 'paid' : paid > 0 ? 'part' : 'open';
      b.left = b.state === 'paid' || b.skipped ? 0 : b.total - paid;
      b.overdue = b.left > 0 && due < today;
      b.paidOn = b.state !== 'paid' ? null : by.length ? by.map(x => x.e.day).sort().at(-1) : dayOf(b.reminder.done_at);
      b.late = !!by.length && b.state === 'paid' && b.paidOn > due;
      return b;
    }

    // Whether a message is about this: from the same company, or the same instalment of a loan
    function about(r) {
      return (!!c.payee_key && r.payee_key === c.payee_key) || (c.kind === 'loan' && r.kind === 'loan' && r.amount != null && paise(r.amount) === wanted);
    }
  }
}

// Money that a person has from you, or you from them. Only what you linked counts: you may pay them for other things too.
function personal(c, own, today) {
  const back = c.kind === 'borrowed' ? 'debit' : 'credit';
  const total = paise(c.amount) + own.reduce((s, e) => s + (e.t.direction === back ? 0 : e.sum), 0), by = own.filter(e => e.t.direction === back);
  const paid = by.reduce((s, e) => s + e.sum, 0), left = c.done_at ? 0 : Math.max(0, total - paid), due = c.starts_on ?? null, last = by.at(-1)?.day ?? null;
  const b = { reminder: { id: `due|${c.id}`, kind: c.kind, payee: c.name, payee_key: c.payee_key ?? null, amount: total / 100, min_amount: null, due_on: due ?? c.made_on ?? today, billed_on: null, bank: null, last4: null,
    raw_sms: null, done_at: c.done_at ?? null, created_at: null, deleted_at: null, commitment_id: c.id, payment_method_id: null },
    commitment: c, day: due, account: null, card: null, stored: false, skipped: false, made: null, due, least: null, estimated: false, interest: false, check: null, total, payments: by.map(e => e.t), paid,
    state: !left ? 'paid' : paid ? 'part' : 'open', left, overdue: left > 0 && !!due && due < today, paidOn: left ? null : last, late: !left && !!due && !!last && last > due, now: !!due && today >= soonFrom(due) };
  return { commitment: c, dues: [b], due: left && b.now ? b : null, next: left && due && !b.now ? b : null, left, counts: left, timesLeft: null, finished: !left, overdue: b.overdue, payments: own.map(e => e.t) };
}

// ---- A purchase that a card takes in instalments ---------------------------------------

// Its price comes off the running bill on the day it is turned into EMI, and each bill then has one instalment.
// bills: when bills of this card were made, as far as messages or you told. Gives { state, moves }: moves change what you owe on the card, as entries do.
export function emiOf(c, { card, rows, bills, today, dayOf }) {
  const purchase = rows.find(t => t.commitment_id === c.id && t.direction === 'debit') ?? null, amount = paise(c.amount), price = c.price == null ? null : paise(c.price);
  const moves = [], times = c.times ?? 0, until = c.done_at ? dayOf(c.done_at) : today;         // settled early: no more instalments after that
  if (purchase && price != null) {
    const day = [purchase.occurred_on, c.made_on ?? purchase.occurred_on].sort()[1];
    moves.push({ t: null, day, at: day === purchase.occurred_on ? Date.parse(purchase.created_at) : -Infinity, owe: -price });
  }
  let billed = 0, next = null;
  for (let i = 0; c.starts_on && i < Math.min(times, MOST); i++) {
    const wanted = dueDate(c, i, card.bill_day ?? undefined);
    // The bank does not make every bill on the same day
    const day = bills.filter(d => Math.abs(daysBetween(d, wanted)) <= SAME_BILL).sort((a, b) => Math.abs(daysBetween(a, wanted)) - Math.abs(daysBetween(b, wanted)) || (a < b ? -1 : 1))[0] ?? wanted;
    if (day > until) { next = day; break; }
    billed++;
    moves.push({ t: null, day, at: -Infinity, owe: amount });
  }
  const timesLeft = c.done_at ? 0 : times - billed, left = timesLeft * amount;
  return { moves, blocked: price == null || !timesLeft ? left : Math.round((price * timesLeft) / (c.times_all ?? times)),
    state: { commitment: c, dues: [], due: null, next: timesLeft ? next : null, left, counts: left, timesLeft, finished: !timesLeft, overdue: false, payments: purchase ? [purchase] : [] } };
}

// ---- Changing one -----------------------------------------------------------------------

// Where a changed schedule goes on: at the oldest month that is not paid. Older ones stay as they were, and their payments are not counted again.
// { starts_on, due_day, times, counts_from, settled }: settled are months after it that are paid already
export function goesOn(state, now) {
  const c = state.commitment, open = state.due ?? state.next;
  if (!open) return { starts_on: c.starts_on, due_day: c.due_day ?? null, times: c.times ?? null, counts_from: c.counts_from ?? null, settled: [] };
  // A month that is paid in part keeps that part
  const since = open.payments.length ? new Date(Math.min(...open.payments.map(t => Date.parse(t.created_at))) - 1).toISOString() : now;
  return { starts_on: open.due, due_day: c.due_day ?? null, times: state.timesLeft == null ? null : state.timesLeft + state.dues.filter(b => b.state === 'paid' && b.due > open.due).length, counts_from: since,
    settled: state.dues.filter(b => b.state === 'paid' && b.due > open.due) };
}

// From when the payments of a new one count: the first month may be paid already
export const countsFrom = (startsOn, kind, now, dayOf) => { const first = addDays(startsOn, -(EARLY[kind] ?? 0)); return first < dayOf(now) ? new Date(`${first}T00:00:00Z`).toISOString() : now; };
