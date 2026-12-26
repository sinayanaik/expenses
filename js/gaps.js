// What a card bill has and your entries do not, or the other way round: how much it is, and what it may be.
// Only an entry changes how much it is. The reasons are hints: each names something that you can put right.
// Pure functions, sums in whole paise. js/cards.js calls them. android/core/.../Gaps.kt has the same, and golden.json compares the two.
import { addDays, daysBetween } from './reminders.js';

export const TINY = 100;                                            // less than a rupee is rounding
const LAST_DAYS = 3;                                                // what you bought on the last days before a bill may come into the next one
const LAG = 5;                                                      // so many days it can take until money back shows in the limit
const ROUNDED = 200;                                                // some banks write the limit without paise
const TWICE = 3;                                                    // the same purchase, entered again so many days later
const REFUND = 120;                                                 // a purchase can come back for so long
const COST = 0.1, LATE_FEE = 160000;                                // interest and tax of up to two months, and the highest late fee with its tax
const TAX = 0.18;                                                   // on the interest that is in an instalment

const total = events => events.reduce((s, e) => s + e.owe, 0);
const text = (a, b) => (a < b ? -1 : a > b ? 1 : 0);
const newestFirst = (a, b) => text(b.day, a.day) || b.at - a.at || text(b.t.id, a.t.id);

// Which of the last entries before a bill are not in it but in the next one: exactly one, or all of the last days. The bill is off by `off`.
// events: [{ t, day, at, owe }]
export function inTheNextBill(events, made, off) {
  const last = events.filter(e => e.day <= made && daysBetween(e.day, made) < LAST_DAYS).sort(newestFirst);
  const fits = group => group.length > 0 && Math.abs(total(group) + off) < TINY;
  const one = last.find(e => fits([e]));
  if (one) return [one];
  for (let back = 0; back < LAST_DAYS; back++) {
    const all = last.filter(e => daysBetween(e.day, made) <= back), found = [all, all.filter(e => e.owe > 0)].find(fits);
    if (found) return found;
  }
  return [];
}

// ---- What the limit says -----------------------------------------------------------

// Two messages that tell what is left of the limit also tell how much was spent between them. What the entries do not have of that:
// [{ paise, from, to }], less than 0 when more came back than the entries say. events: those of all cards that share the limit,
// [{ t, day, at, owe, limit }], where limit is null when the message does not say.
export function limitJumps(events) {
  const mixed = new Set(events.filter(e => e.limit != null && e.owe <= 0).map(e => e.day));
  // Nobody tells the order of a day. When everything was spent, the limit only went down
  const told = events.filter(e => e.limit != null).sort((a, b) => text(a.day, b.day) || (mixed.has(a.day) ? a.at - b.at : b.limit - a.limit) || text(a.t.id, b.t.id));
  const others = events.filter(e => e.limit == null).sort((a, b) => text(a.day, b.day) || text(a.t.id, b.t.id));
  const jumps = [], old = new Set();
  let open = [], at = 0;                                            // what the limit may not have yet
  told.forEach((now, i) => {
    const before = told[i - 1], came = [];
    for (; at < others.length && others[at].day <= now.day; at++) came.push(others[at]);
    if (!before) {
      open = came.filter(e => (e.owe > 0 ? e.day === now.day : daysBetween(e.day, now.day) <= LAG));
      for (const e of open) old.add(e);
      return;
    }
    open.push(...came);
    const sure = open.filter(e => !old.has(e) && (e.owe > 0 ? e.day < now.day : daysBetween(e.day, now.day) > LAG)), may = open.filter(e => !sure.includes(e));
    const off = before.limit - now.limit - now.owe - total(sure);
    let has = [];
    for (const some of [may, may.filter(e => e.owe > 0), may.filter(e => e.owe <= 0), ...may.map(e => [e])]) if (Math.abs(off - total(some)) < Math.abs(off - total(has))) has = some;
    const paise = off - total(has);
    if (Math.abs(paise) >= ROUNDED) jumps.push({ paise, from: before.day, to: now.day });
    open = open.filter(e => !sure.includes(e) && !has.includes(e) && !(old.has(e) && (e.owe > 0 || daysBetween(e.day, now.day) > LAG)));
  });
  return jumps;
}

// ---- What it may be ------------------------------------------------------------------

// The reasons for a gap, and what is left without one: { reasons: [{ type, paise, t, other, from, to, count, why }], rest }
//   higher  waiting: messages under To review   deleted, elsewhere: an entry of that sum that you deleted, or that is on another account
//           limit: the limit fell by that, between two days   charges: likely after a late (why) or partial payment, or with EMI   nowhere: has no account
//   lower   twice   sent: your bank paid that to a card   elsewhere: a payment on another card   refund: that purchase may have come back   limit
// paise: the bill, less what the entries say. from, made: the days. own: what is on the card, others: entries on other accounts, deleted: of this card,
// waiting: [{ day, owe }] of this card, jumps: of its limit, less those in `claimed`, sent: payments from your bank that nothing else used,
// back: what came back of a purchase, prev: the bill before, emi: instalments in this one
export function reasonsFor({ paise, from, made, own, others, deleted, waiting, jumps, claimed, sent, back, prev, emi }) {
  const reasons = [], has = (e, a = from, z = made) => e.day >= a && e.day <= z, equal = (a, b) => Math.abs(a - b) < TINY;
  const reason = (type, sum, more) => ({ type, paise: sum, t: null, other: null, from: null, to: null, count: 0, why: null, ...more });
  let rest = paise;
  const take = r => { reasons.push(r); rest -= r.paise; };
  const wait = waiting.filter(e => has(e));
  if (wait.length) take(reason('waiting', total(wait), { count: wait.length }));
  const near = jumps.filter(j => !claimed.has(j) && j.to >= from && j.from <= made);

  if (rest >= TINY) {
    const gone = deleted.filter(d => has(d) && d.owe > 0 && !own.some(e => e.owe === d.owe && Math.abs(daysBetween(e.on, d.day)) < TWICE)).sort(newestFirst).map(e => ['deleted', e]);
    const away = others.filter(e => has(e) && e.flow === 'spent').sort((a, b) => !!a.t.payment_method_id - !!b.t.payment_method_id || newestFirst(a, b)).map(e => ['elsewhere', e]);
    const left = [...gone, ...away];
    const find = (sum, a, z) => {
      const i = left.findIndex(([, e]) => has(e, a, z) && equal(Math.abs(e.owe), sum));
      if (i < 0) return false;
      const [[type, e]] = left.splice(i, 1);
      take(reason(type, Math.abs(e.owe), { t: e.t }));
      return true;
    };
    if (!find(rest)) {
      for (const j of near) {
        if (j.paise <= 0 || j.paise >= rest + TINY) continue;
        claimed.add(j);
        if (!find(j.paise, j.from < from ? from : j.from, j.to > made ? made : j.to)) take(reason('limit', j.paise, { from: j.from, to: j.to }));
      }
      if (rest >= TINY) find(rest);
    }
    const why = !prev ? null : prev.late ? 'late' : prev.total != null && prev.paid < prev.total && prev.state !== 'paid' ? 'part' : null;
    if (rest >= TINY && why && rest <= prev.total * COST + LATE_FEE) take(reason('charges', rest, { why }));
    else if (rest >= TINY && emi > 0 && rest <= emi * TAX) take(reason('charges', rest, { why: 'emi' }));
    // Not the same sum, but nobody knows where it belongs
    if (rest >= TINY) for (const [, e] of left.filter(([type, e]) => type === 'elsewhere' && !e.t.payment_method_id && Math.abs(e.owe) < rest + TINY).slice(0, 3)) reasons.push(reason('nowhere', Math.abs(e.owe), { t: e.t }));
  } else if (rest <= -TINY) {
    const sum = -rest, bought = own.filter(e => e.owe > 0 && equal(e.owe, sum)).sort(newestFirst);
    const again = bought.filter(e => has(e)).map(e => [e, bought.find(o => o !== e && newestFirst(e, o) < 0 && Math.abs(daysBetween(e.on, o.on)) < TWICE && (!e.t.merchant_key || !o.t.merchant_key || e.t.merchant_key === o.t.merchant_key))]).find(([, o]) => o);
    if (again) reasons.push(reason('twice', -sum, { t: again[0].t, other: again[1].t }));
    const paid = sent.filter(e => has(e) && equal(Math.abs(e.owe), sum)).sort(newestFirst)[0], away = others.filter(e => has(e) && e.flow === 'bill' && e.t.direction === 'credit' && equal(Math.abs(e.owe), sum)).sort(newestFirst)[0];
    if (paid) reasons.push(reason('sent', -sum, { t: paid.t }));
    if (away) reasons.push(reason('elsewhere', -sum, { t: away.t }));
    const returned = !again && !paid && bought.find(e => e.on <= made && daysBetween(e.on, made) <= REFUND && !back.has(e.t.id));
    if (returned) reasons.push(reason('refund', -sum, { t: returned.t }));
    const jump = near.find(j => equal(-j.paise, sum));
    if (jump) { claimed.add(jump); reasons.push(reason('limit', -sum, { from: jump.from, to: jump.to })); }
  }
  return { reasons, rest: rest >= TINY ? rest : 0 };
}

// An entry that was gone again within minutes: you took it back. That one is not to be suggested
const SOON = 10 * 60000;
export const takenBack = t => !!t.created_at && Date.parse(t.deleted_at) - Date.parse(t.created_at) < SOON;

// How far back something that is not accounted for is counted
export const A_YEAR_BACK = 365;
export const isRecent = (made, today) => made >= addDays(today, -A_YEAR_BACK);
