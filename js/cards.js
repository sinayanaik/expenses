// Credit cards and everything else that is still to be paid: each bill, what is left of it, and what you owe on each card.
// One pass works all of it out. Every screen and every reminder reads it from here, so they cannot disagree.
// Pure functions, sums in whole paise. android/core/.../Cards.kt has the same, and golden.json compares the two.
import { flowOf, flows, paise, entriesOf, startOf, billCycle, refundsOf, accountOf as ownerOf } from './accounts.js';
import { accountOf, addDays, daysBetween, whoOf, SAME_BILL } from './reminders.js';
import { commitmentsOf, emiOf, inMonth } from './commitments.js';
import { TINY, inTheNextBill, limitJumps, reasonsFor, isRecent } from './gaps.js';
import { limitIn } from './parser/parse.js';

const EARLY = { card: 20, bill: 10, loan: 7, autopay: 1 };            // a payment counts from that many days before the due date, or from the message
const LATE = 45;                                                    // and until so many days after it. Then nobody needs to be reminded
const TAKEN = 2;                                                    // autopay that did not show up as an entry after so many days is not waited for
const BOTH_SIDES = 5;                                               // the bank and the card tell of one payment within so many days
const A_WEEK = 7;                                                   // at least that long after a bill was made it is due
const MONTHS_BACK = 24;                                             // that far back bills are worked out from entries

const localDay = at => new Date(at).toLocaleDateString('en-CA');
const END_OF_DAY = Infinity;                                        // a bill is made after everything else of its day

// ---- The days of a card --------------------------------------------------------

// When a bill that is due then was made, as far as the card's settings say: on its last bill day at least a week earlier
export function madeBefore(card, due) {
  if (!card.bill_day) return card.due_after ? addDays(due, -card.due_after) : null;
  const latest = addDays(due, -Math.min(A_WEEK, card.due_after ?? A_WEEK)), here = inMonth(latest, card.bill_day);
  return here <= latest ? here : inMonth(latest, card.bill_day, -1);
}

// When a bill of that day is due: so many days later, or the next time that day of the month comes, at least a week later
export function dueAfter(card, made) {
  if (card.due_after) return addDays(made, card.due_after);
  if (!card.due_day) return null;
  const first = addDays(made, A_WEEK), here = inMonth(first, card.due_day);
  return here >= first ? here : inMonth(first, card.due_day, 1);
}

// The card whose limit this one uses: itself, unless you said that it shares the limit of another
export function limitOf(card, methods) {
  let at = card;
  for (let i = 0; i < 5 && at.limit_from; i++) {
    const next = methods.find(m => m.id === at.limit_from && !m.deleted_at && m.type === 'credit_card');
    if (!next || next.id === card.id) break;
    at = next;
  }
  return at;
}

// ---- What is known, and what came after ------------------------------------------

// on: its own day. day: the one that it counts from, which is later when the bank put it into the next bill
const eventOf = t => ({ t, on: t.occurred_on, day: t.occurred_on, at: Date.parse(t.created_at), owe: (t.direction === 'credit' ? -1 : 1) * paise(t.amount) });
const isAfter = (e, start) => e.day > start.day || (e.day === start.day && e.at > start.at);
const later = (a, b) => (a.day !== b.day ? (a.day < b.day ? 1 : -1) : a.at === b.at ? 0 : a.at < b.at ? 1 : -1);
// The newest of these figures up to the end of a day
const newest = (figures, day = '9999-12-31') => figures.filter(k => k.day <= day).sort(later)[0] ?? null;
// What you owe at the end of a day, from a figure that was true before
const owedFrom = (c, k, day = '9999-12-31') => k.paise
  + c.moves.filter(e => isAfter(e, k) && e.day <= day).reduce((s, e) => s + e.owe, 0)
  - c.fromBank.filter(e => isAfter(e, k) && e.day <= day).reduce((s, e) => s + e.sum, 0);

// ---- The pass -----------------------------------------------------------------------

// { due, cards, commitments, totals }
// due: what is still to be paid or was just paid, the next one first. Each is a bill:
//   { reminder, account, state: 'open' | 'part' | 'paid', paid, left, overdue,          left is null when only a minimum is known
//     made, due, total, least, estimated, interest, paidOn, late, payments, check,      estimated: from your entries, no bill was seen
//     gap, first }                                     what is not accounted for, see explain(). first: the entries of a bill that has none before it
// cards: { card, entries, owed, counts, known, bills (newest first), bill, since, next, limit, left, shares, emi, missing, extra, jumps }
//   emi: what is still to come into its bills, of purchases that it takes in instalments
//   missing, extra: what its bills have and your entries do not, and the other way round.   jumps: what the limit says is missing since the last bill
// commitments: what js/commitments.js knows of rent, loans and the others. Their months are in `due` too.
// Only to say why a bill is off: deleted, entries that you removed; waiting, payments that are not saved yet: [{ day, direction, amount, payment_method_id }]
export function cardsOf({ reminders, rows, methods, categories, commitments = [], deleted = [], waiting = [], today, dayOf = localDay }) {
  const live = methods.filter(m => !m.deleted_at), cat = new Map(categories.map(c => [c.id, c])), categoryOf = id => cat.get(id);
  const cards = live.filter(m => m.type === 'credit_card').map(card => {
    const entries = entriesOf(card, live, rows), start = startOf(card, entries, dayOf);
    return { card, entries, bills: [], emis: [], fromBank: [],                 // fromBank: payments that only your bank or you told of, not the card
      moves: entries.map(eventOf),
      figures: start ? [{ day: start.day, at: start.at, paise: start.paise, bill: null }] : [] };
  });

  const made = (r, card) => {
    if (r.kind !== 'card') return null;
    if (r.billed_on && r.billed_on <= r.due_on) return r.billed_on;
    const day = card && madeBefore(card.card, r.due_on), came = r.created_at && dayOf(r.created_at);
    return day && came && came < day ? came : day || null;          // it cannot be made after it came
  };
  const promised = commitmentsOf({ commitments, reminders, rows, today, dayOf, isCardBill: t => flowOf(t, categoryOf(t.category_id)) === 'bill' });
  const bills = reminders.filter(r => !promised.joined.has(r)).map(r => {
    const account = accountOf(r, live), card = r.kind === 'card' ? cards.find(c => c.card.id === account?.id) ?? null : null;
    return { reminder: r, account, card, made: made(r, card), due: r.due_on, estimated: false };
  });
  const list = onlyOnce(bills.filter(b => !b.reminder.deleted_at));
  for (const c of cards) list.push(...withoutMessage(c, bills, today));
  for (const c of commitments.filter(c => c.kind === 'card_emi' && !c.deleted_at)) {
    const on = cards.find(o => o.card.id === c.payment_method_id), made = list.filter(b => b.card === on && b.made && !b.estimated).map(b => b.made);
    const emi = emiOf(c, { card: on?.card ?? {}, rows, bills: on ? made : [], today, dayOf });
    promised.states.push(emi.state);
    if (on) { on.moves.push(...emi.moves); on.emis.push(emi); }
  }
  list.sort(byDue);

  const oldest = list.reduce((d, b) => [d, b.reminder.due_on, b.made ?? d].sort()[0], today);
  const near = rows.filter(t => t.occurred_on >= addDays(oldest, -LATE)).map(t => ({ t, flow: flowOf(t, categoryOf(t.category_id)), day: t.occurred_on, sum: paise(t.amount) }));
  const { used } = promised;                                        // one payment ticks off one bill
  bothSides(near, new Set(cards.map(c => c.card.id))).forEach(id => used.add(id));

  const first = b => {
    if (b.made) return addDays(b.made, 1);
    const r = b.reminder, came = r.created_at ? dayOf(r.created_at) : r.due_on, early = addDays(r.due_on, -EARLY[r.kind]);
    return came < early ? came : early;
  };
  // The next bill of a card, or of a shop, has in it what was left of this one
  const same = (a, b) => (a.card && b.card ? a.card === b.card : whoOf(a.reminder) === whoOf(b.reminder));
  const next = new Map(list.map((b, i) => [b, ['card', 'bill'].includes(b.reminder.kind) ? list.slice(i + 1).find(o => o.reminder.kind === b.reminder.kind && o.reminder.due_on > b.reminder.due_on && same(o, b)) ?? null : null]));

  for (const b of list) {
    const { reminder: r, card } = b;
    if (b.estimated) {
      const k = newest(card.figures, b.made);
      b.total = k ? owedFrom(card, k, b.made) : null;
      r.amount = b.total == null ? null : b.total / 100;
    } else b.total = r.amount == null ? null : paise(r.amount);
    b.least = r.min_amount == null ? null : paise(r.min_amount);
    b.check = card && b.made ? check(b, categoryOf) : null;
    b.first = card && b.made && b.total != null && !b.estimated && !b.check ? before(b) : null;
    if (card && b.made && b.total != null) card.figures.push({ day: b.made, at: END_OF_DAY, paise: b.total, bill: b });

    const from = first(b), until = next.get(b) ? addDays(first(next.get(b)), -1) : addDays(r.due_on, LATE);
    pay(b, near.filter(e => !used.has(e.t.id) && e.day >= from && e.day <= until), { used, until, dayOf });
    b.interest = false;
    b.overdue = b.state !== 'paid' && r.kind !== 'autopay' && r.due_on < today && b.due != null;
    if (r.kind === 'card' && b.overdue) {
      b.interest = b.total != null && b.least > 0 && b.paid >= b.least;       // the minimum is paid: not late, but the rest costs interest
      b.overdue = !b.interest && !(b.estimated && b.total == null);           // nobody knows whether there was anything to pay
    }
    card?.bills.unshift(b);
  }

  explain(cards, { rows, live, near, used, deleted, waiting, today, categoryOf });
  const shown = cards.map(c => finish(c, { live, today, categoryOf })).filter(c => !c.card.archived || (c.bill && !c.bill.estimated && c.bill.state !== 'paid'));
  for (const c of shown) {
    const group = cards.filter(o => !o.card.archived && limitOf(o.card, live).id === limitOf(c.card, live).id), limit = limitOf(c.card, live).credit_limit;
    c.limit = limit == null ? null : paise(limit);
    c.shares = group.filter(o => o !== c).map(o => o.card);
    // The limit is taken up by the whole price of a purchase on EMI, and given back with each instalment
    c.left = c.limit == null || group.some(o => o.owed == null) || c.card.archived ? null : c.limit - group.reduce((s, o) => s + o.owed + o.emis.reduce((n, e) => n + e.blocked, 0), 0);
  }
  shown.sort(byNextDay);

  const due = list.filter(b => {
    const r = b.reminder, late = daysBetween(r.due_on, today);
    if (late > (r.kind === 'autopay' ? TAKEN : LATE) || b.due == null) return false;
    if (b.estimated && (b.total == null ? late > 0 : b.total <= 0)) return false;       // not known, or nothing to pay
    return b.state === 'paid' || !next.get(b);
  });
  // Of a commitment every month that is not paid stays: the next one has nothing of it in it
  const months = promised.states.filter(s => s.commitment.kind !== 'lent').flatMap(s => s.dues.filter(b => b.now && (b.state !== 'paid' || daysBetween(b.due, today) <= LATE)));
  const states = promised.states.sort((a, b) => (a.commitment.name.toLowerCase() < b.commitment.name.toLowerCase() ? -1 : a.commitment.name.toLowerCase() > b.commitment.name.toLowerCase() ? 1 : a.commitment.id < b.commitment.id ? -1 : 1));
  return { due: months.length ? [...due, ...months].sort(byDue) : due, cards: shown, commitments: states, totals: totals(shown, due, live, months, states) };
}

export const comingUp = question => cardsOf(question).due;
const byDue = (a, b) => (a.reminder.due_on < b.reminder.due_on ? -1 : a.reminder.due_on > b.reminder.due_on ? 1 : a.reminder.id < b.reminder.id ? -1 : 1);

// Two devices may each have a bill of their own for one month. The one with an SMS counts, or else the one that came last.
function onlyOnce(bills) {
  const better = (a, b) => !!a.reminder.raw_sms - !!b.reminder.raw_sms || (a.reminder.created_at > b.reminder.created_at ? 1 : a.reminder.created_at < b.reminder.created_at ? -1 : a.reminder.id < b.reminder.id ? 1 : -1);
  return bills.filter(b => !b.card || !bills.some(o => o !== b && o.card === b.card && Math.abs(daysBetween(o.reminder.due_on, b.reminder.due_on)) <= SAME_BILL && better(o, b) > 0));
}

// The bills that no message told of: on every bill day since something is known about the card, and always the last one
function withoutMessage(c, bills, today) {
  const { card } = c;
  if (!card.bill_day || card.archived) return [];
  const told = bills.filter(b => b.card === c && b.made);          // also removed ones: those are not to come back
  const since = [...c.figures.map(k => k.day), ...told.filter(b => !b.reminder.deleted_at && b.reminder.amount != null).map(b => b.made)].sort()[0];
  const out = [];
  for (let back = 0, last = true; back <= MONTHS_BACK; back++) {
    const day = inMonth(today, card.bill_day, -back);
    if (day >= today) continue;
    const wanted = last || (since && day >= since);
    last = false;
    if (!wanted) break;
    if (told.some(b => Math.abs(daysBetween(b.made, day)) <= SAME_BILL)) continue;
    const due = dueAfter(card, day);
    out.push({ card: c, account: card, made: day, due, estimated: true, reminder: { id: `est|${card.id}|${day}`, kind: 'card', payee: card.name, payee_key: null, amount: null, min_amount: null,
      due_on: due ?? addDays(day, EARLY.card), billed_on: day, bank: card.bank ?? null, last4: card.last4 ?? null, payment_method_id: card.id, raw_sms: null, done_at: null, created_at: null, deleted_at: null } });
  }
  return out;
}

// Your bank's side of the payments that the card told of too: each is one payment, so it cannot pay another bill
function bothSides(near, cards) {
  const taken = new Set(), out = near.filter(e => e.flow === 'bill' && e.t.direction === 'debit');
  const byDay = (a, b) => (a.day < b.day ? -1 : a.day > b.day ? 1 : a.t.id < b.t.id ? -1 : 1);
  for (const came of near.filter(e => e.flow === 'bill' && e.t.direction === 'credit' && cards.has(e.t.payment_method_id)).sort(byDay)) {
    const apart = e => Math.abs(daysBetween(e.day, came.day));
    const sent = out.filter(e => e.sum === came.sum && e.t.payment_method_id !== came.t.payment_method_id && !taken.has(e.t.id) && apart(e) <= BOTH_SIDES).sort((a, b) => apart(a) - apart(b) || byDay(a, b))[0];
    if (sent) taken.add(sent.t.id);
  }
  return taken;
}

// Instalments that came into a bill, less the price of what was turned into them
const emiMoves = moves => moves.reduce((s, e) => s + (e.t ? 0 : e.owe), 0);

const sumOf = events => events.reduce((s, e) => s + e.sum, 0);

// Finds what paid this bill among the entries that `could`
function pay(b, could, { used, until, dayOf }) {
  const { reminder: r, card, account, total, least } = b;
  const out = could.filter(e => e.t.direction === 'debit');
  let by;
  if (r.kind === 'card') {
    by = account ? could.filter(e => e.t.direction === 'credit' && e.flow === 'bill' && e.t.payment_method_id === account.id) : [];
    const sent = out.find(e => e.flow === 'bill' && (e.sum === total || e.sum === least));       // the bank account's side of it
    const credited = sumOf(by);
    if (sent && sent.sum > credited) {
      by = [sent];
      card?.fromBank.push({ on: sent.day, day: sent.day, at: Date.parse(sent.t.created_at), sum: sent.sum - credited, t: sent.t });
    }
    // You said that it is paid, and nothing else shows it
    if (r.done_at && total > sumOf(by)) { const day = [dayOf(r.done_at), until].sort()[0]; card?.fromBank.push({ on: day, day, at: Date.parse(r.done_at), sum: total - sumOf(by), t: null }); }
  } else if (r.done_at) by = [];
  else {
    const named = out.filter(e => e.t.merchant_key && e.t.merchant_key === r.payee_key);
    const exact = named.find(e => e.sum === total)
      ?? out.find(e => e.sum === total && e.flow !== 'bill' && Math.abs(daysBetween(r.due_on, e.day)) <= (r.kind === 'autopay' ? TAKEN : 7));
    by = exact ? [exact] : r.kind === 'bill' ? named : [];
  }
  for (const e of by) used.add(e.t.id);
  b.payments = by.map(e => e.t);
  b.paid = sumOf(by);
  const nothing = r.kind === 'card' && total != null && total <= 0;
  b.state = r.done_at || nothing || (b.paid > 0 && b.paid >= (total ?? least)) ? 'paid' : b.paid > 0 ? 'part' : 'open';
  b.left = b.state === 'paid' ? 0 : total == null ? null : total - b.paid;
  // The day on which it was paid in full
  let sum = 0;
  const last = nothing || (total ?? least) == null ? null : [...by].sort((x, y) => (x.day < y.day ? -1 : x.day > y.day ? 1 : 0)).find(e => (sum += e.sum) >= (total ?? least));
  b.paidOn = last?.day ?? (r.done_at ? dayOf(r.done_at) : null);
  b.late = !!last && b.due != null && last.day > b.due;
}

// What the bill should be: the figure before it and everything since. The rest is fees, interest, or entries you do not have.
function check(b, categoryOf) {
  const c = b.card, before = newest(c.figures, b.made);
  if (!before) return null;
  const here = e => isAfter(e, before) && e.day <= b.made, moves = c.moves.filter(here), bank = c.fromBank.filter(here), expected = owedFrom(c, before, b.made);
  const k = {
    before: { paise: before.paise, day: before.day, bill: before.bill?.reminder.id ?? null, estimated: !!before.bill?.estimated },
    from: before.bill ? addDays(before.day, 1) : before.day,        // the days that these sums cover
    sums: flows(moves.filter(e => e.t && e.on === e.day).map(e => e.t), categoryOf),
    emi: emiMoves(moves),
    bank: sumOf(bank.filter(e => e.on === e.day)),
    earlier: earlierOnes(moves, bank), later: 0,                    // from the last days of the bill before, and what is only in the next one
    expected, difference: b.estimated || b.total == null ? null : b.total - expected,
  };
  if (k.difference == null || Math.abs(k.difference) < TINY) return k;
  const next = inTheNextBill([...moves.filter(e => e.t && e.on === e.day), ...bank.filter(e => e.t && e.on === e.day).map(e => ({ t: e.t, day: e.day, at: e.at, owe: -e.sum, of: e }))], b.made, k.difference);
  for (const e of next) (e.of ?? e).day = addDays(b.made, 1);
  k.later = next.reduce((s, e) => s + e.owe, 0);
  k.expected -= k.later;
  k.difference += k.later;
  return k;
}

const earlierOnes = (moves, bank) => moves.filter(e => e.t && e.on !== e.day).reduce((s, e) => s + e.owe, 0) - sumOf(bank.filter(e => e.on !== e.day));

// A bill without one before it: what your entries of its month add up to. The rest may be from before.
function before(b) {
  const { card, moves } = b.card, from = addDays(card.bill_day ? inMonth(b.made, card.bill_day, -1) : addDays(b.made, -30), 1), own = moves.filter(e => e.day >= from && e.day <= b.made);
  return { from, paise: own.reduce((s, e) => s + e.owe, 0), count: own.filter(e => e.t).length };
}

// Every bill gets its gap, or null: { paise, from, ok, reasons, rest }. paise: what the bill has and your entries do not, less than 0 when they have more.
// from: the first day on which it may have come about. ok: you said that it can stay so. reasons, rest: see reasonsFor() in js/gaps.js
function explain(cards, { rows, live, near, used, deleted, waiting, today, categoryOf }) {
  for (const b of cards.flatMap(c => c.bills)) {
    const off = b.check?.difference ?? null;
    b.gap = off == null || Math.abs(off) < TINY ? null : { paise: off, from: b.check.from, ok: b.reminder.gap_ok != null && Math.abs(paise(b.reminder.gap_ok) - off) < TINY, reasons: [], rest: Math.max(0, off) };
  }
  const groups = Map.groupBy(cards, c => limitOf(c.card, live).id), home = new Map(live.map(m => [m.id, ownerOf(m, live).id]));
  for (const group of groups.values()) {
    const jumps = limitJumps(group.flatMap(c => c.moves.filter(e => e.t).map(e => ({ t: e.t, day: e.on, at: e.at, owe: e.owe, limit: e.t.raw_sms ? left(e.t.raw_sms) : null }))));
    const claimed = new Set();                                      // one gap is told of once, also when cards share the limit
    for (const c of group) Object.assign(c, { limits: jumps, claimed });
  }
  // Its message names the account, or the bill there adds up with it: then it is not from here
  const certain = t => { const m = home.has(t.payment_method_id) ? live.find(m => m.id === t.payment_method_id) : null; return !!m?.last4 && !!t.raw_sms?.includes(m.last4); };
  const fits = t => cards.find(c => c.card.id === home.get(t.payment_method_id))?.bills.some(b => b.check?.difference != null && !b.gap && t.occurred_on >= b.check.from && t.occurred_on <= b.made);
  const open = cards.flatMap(c => c.bills.filter(b => b.gap && !b.gap.ok)).sort((a, b) => (a.made < b.made ? -1 : a.made > b.made ? 1 : a.reminder.id < b.reminder.id ? -1 : 1));
  const events = open.length ? rows.map(t => ({ ...eventOf(t), flow: flowOf(t, categoryOf(t.category_id)) })) : [];
  const { back } = open.length ? refundsOf(rows, categoryOf) : { back: null };
  for (const b of open) {
    const c = b.card, id = c.card.id, known = newest(c.figures.filter(f => f.day < b.made && !f.bill?.estimated));
    b.gap.from = known?.bill ? addDays(known.day, 1) : known?.day ?? b.check.from;
    Object.assign(b.gap, reasonsFor({ paise: b.gap.paise, from: b.gap.from, made: b.made, own: c.moves.filter(e => e.t),
      others: events.filter(e => home.get(e.t.payment_method_id) !== id && !certain(e.t) && !fits(e.t)),
      deleted: deleted.filter(t => home.get(t.payment_method_id) === id).map(eventOf), waiting: waiting.filter(w => home.get(w.payment_method_id) === id).map(w => ({ day: w.day, owe: (w.direction === 'credit' ? -1 : 1) * paise(w.amount) })),
      jumps: c.limits, claimed: c.claimed, sent: near.filter(e => e.flow === 'bill' && e.t.direction === 'debit' && !used.has(e.t.id)).map(e => eventOf(e.t)), back,
      prev: c.bills.find(o => o.reminder.id === b.check.before.bill) ?? null, emi: c.moves.filter(e => !e.t && e.owe > 0 && e.day >= b.check.from && e.day <= b.made).reduce((s, e) => s + e.owe, 0) }));
  }
  for (const c of cards) {
    const last = c.bills.find(b => b.made)?.made ?? null, recent = c.bills.filter(b => b.gap && !b.gap.ok && isRecent(b.made, today));
    c.missing = recent.reduce((s, b) => s + Math.max(0, b.gap.paise), 0);
    c.extra = recent.reduce((s, b) => s + Math.max(0, -b.gap.paise), 0);
    c.off = recent.length;
    c.jumps = c.limits.filter(j => j.paise > 0 && last && j.to > last && !c.claimed.has(j));
  }
}
const left = raw => { const limit = limitIn(raw); return limit == null ? null : paise(limit); };

// What follows once all bills of a card are known
function finish(c, { live, today, categoryOf }) {
  const { card, entries, bills } = c, k = newest(c.figures), bill = bills[0] ?? null;
  c.owed = k ? owedFrom(c, k) : null;
  // The last figure that you or the bank gave: a bill that is worked out is none
  const given = newest(c.figures.filter(f => !f.bill?.estimated));
  c.known = given && { day: given.day, bill: given.bill?.reminder.id ?? null };
  c.bill = bill;
  c.emi = c.emis.reduce((s, e) => s + e.state.left, 0);
  if (bill && bill.state !== 'paid' && c.owed != null) {
    // You never have to pay more than you owe: money back from a shop comes off the bill too. Only when what you owe is newer than the bill.
    const covers = bill.made ? given.day > bill.made || given.bill === bill || (bill.estimated && bill.total != null) : !given.bill && given.at > Date.parse(bill.reminder.created_at);
    const most = Math.max(0, c.owed);
    if (covers && (bill.left == null ? most === 0 : bill.left > most)) {
      bill.left = most;
      if (!most) Object.assign(bill, { state: 'paid', overdue: false, interest: false });
    }
  }
  // What the totals add up: all you owe on it, or the bill alone while the day it was made is not known
  c.counts = c.owed ?? (bill && bill.state !== 'paid' ? bill.left : null);
  const last = bills.find(b => b.made)?.made ?? null;
  const from = last ? addDays(last, 1) : card.bill_day ? billCycle(card.bill_day, today).from : null;
  c.since = from && { from, ...flows(entries.filter(t => t.occurred_on >= from), categoryOf), emi: emiMoves(c.moves.filter(e => e.day >= from)),
    earlier: earlierOnes(...[c.moves, c.fromBank].map(list => list.filter(e => e.on < from && e.day >= from))) };
  let day = card.bill_day ? billCycle(card.bill_day, today).bill : null;
  if (day && last && daysBetween(last, day) <= SAME_BILL) day = billCycle(card.bill_day, addDays(day, 1)).bill;       // this month's was made already
  c.next = day && { made: day, due: dueAfter(card, day) };
  return c;
}

// What has to be paid first comes first, then the card whose bill is made next
function byNextDay(a, b) {
  const day = c => [c.bill && c.bill.state !== 'paid' && c.bill.due ? '0' + c.bill.due : c.next ? '1' + c.next.made : '2', c.card.name.toLowerCase(), c.card.id];
  const [x, y] = [day(a), day(b)], i = x.findIndex((v, n) => v !== y[n]);
  return i < 0 ? 0 : x[i] < y[i] ? -1 : 1;
}

// Everything together. minimum is of cards only and leaves out the bills in `noMinimum`; owed leaves out the cards in `notKnown`, and has only the bill of those in `billOnly`.
// missing, extra, gaps: what is not accounted for in the bills of a year, what your entries have too much, and how many bills are off.
// cardBills: how many of the bills are of cards. promised: how much of owed is no card's. lent: what others owe you
function totals(cards, due, methods, months, states) {
  const now = cards.filter(c => !c.card.archived);
  // Also bills of cards that are not in the app
  const open = [...cards.map(c => c.bill).filter(Boolean), ...due.filter(b => b.reminder.kind === 'card' && !b.card)].filter(b => b.state !== 'paid');
  const known = now.filter(c => c.counts != null), dues = months.filter(b => b.state !== 'paid');
  const owing = states.filter(s => s.commitment.kind !== 'lent' && !s.finished), promised = owing.length ? owing.reduce((s, x) => s + x.counts, 0) : null;
  const lent = states.filter(s => s.commitment.kind === 'lent' && !s.finished);
  const limits = [...new Map(now.filter(c => c.left != null).map(c => [limitOf(c.card, methods).id, c])).values()];
  return {
    due: [...open, ...dues].reduce((s, b) => s + (b.left ?? 0), 0), bills: open.length + dues.length, noAmount: open.filter(b => b.left == null).length, overdue: [...open, ...dues].filter(b => b.overdue).length,
    cardBills: open.length, promised, lent: lent.length ? lent.reduce((s, x) => s + x.left, 0) : null,
    minimum: open.reduce((s, b) => s + (b.least == null ? 0 : Math.min(Math.max(0, b.least - b.paid), b.left ?? Infinity)), 0), noMinimum: open.filter(b => b.least == null).length,
    owed: known.length || promised != null ? known.reduce((s, c) => s + c.counts, promised ?? 0) : null, notKnown: now.length - known.length, billOnly: known.filter(c => c.owed == null).length,
    missing: now.reduce((s, c) => s + c.missing, 0), extra: now.reduce((s, c) => s + c.extra, 0), gaps: now.reduce((s, c) => s + c.off, 0),
    limit: limits.length ? limits.reduce((s, c) => s + c.limit, 0) : null, used: limits.length ? limits.reduce((s, c) => s + c.limit - c.left, 0) : null,
  };
}
