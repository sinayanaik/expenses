// Stats screen: this month vs last, what came in, spend by category, payment method, merchant and tag, cashback by card.
// Every sum opens the entries it is made of. The sums are in js/stats.js.
import { liveRows } from '../db.js';
import { statsOf } from '../stats.js';
import { monthRows, seeEntries } from './list.js';
import { h, $, mount, fromPaise, monthKey, shiftMonth, monthLabel, shortMonth, entriesLabel, changeNote, sumLine } from './dom.js';

let month = monthKey();

export async function showStats() {
  const root = $('#view-stats');
  const last = shiftMonth(month, -1);
  const [now, before, categories, methods] = await Promise.all([monthRows(month), monthRows(last), liveRows('categories'), liveRows('payment_methods')]);
  const s = statsOf({ now, before, categories, methods });
  const when = shortMonth(last);
  const see = line => () => seeEntries(line.filter, { month });
  const change = s.spent.before ? Math.round(((s.spent.paise - s.spent.before) / s.spent.before) * 100) : null;
  const go = by => { month = shiftMonth(month, by); showStats(); };

  mount(root,
    h('div', { class: 'month-bar' },
      h('button', { 'aria-label': 'Previous month', onclick: () => go(-1) }, '‹'),
      h('strong', {}, monthLabel(month)),
      h('button', { 'aria-label': 'Next month', onclick: () => go(1) }, '›')),
    h('div', { class: 'tiles' },
      tile('Spent', s.spent, see(s.spent), change == null ? `Nothing spent in ${when}` : `${change > 0 ? '▲' : change < 0 ? '▼' : '='} ${Math.abs(change)}% vs ${fromPaise(s.spent.before)} in ${when}`,
        change > 0 ? 'up' : change < 0 ? 'down' : ''),
      tile('Received', s.received, see(s.received), s.received.before ? `${fromPaise(s.received.before)} in ${when}` : `Nothing received in ${when}`)),
    s.parts.length > 0 && h('section', { class: 'card' },
      h('h3', {}, 'What you received'),
      s.parts.map(l => sumLine({ label: l.label, value: '+' + fromPaise(l.paise), note: `${entriesLabel(l.count)} · ${changeNote(l, when)}`, cls: 'came', see: see(l) })),
      s.net.paise !== s.spent.paise && sumLine({ label: s.net.label, value: fromPaise(s.net.paise), note: changeNote(s.net, when), cls: 'total', see: see(s.net) })),
    bars('Spend by category', s.byCategory, s.spent.paise, when, see),
    bars('Spend by payment method', s.byMethod, s.spent.paise, when, see),
    bars('Top 5 merchants', s.byMerchant.slice(0, 5), s.spent.paise, when, see),
    s.byTag.length > 0 && bars('Spend by tag', s.byTag, s.spent.paise, when, see),
    s.cashbackByMethod.length > 0 && bars('Cashback by card', s.cashbackByMethod, s.cashbackByMethod.reduce((sum, l) => sum + l.paise, 0), when, see));
}

const tile = (label, line, see, note, cls = '') => h('button', { type: 'button', class: 'tile', onclick: see },
  h('span', { class: 'tile-label' }, label, h('span', { class: 'go', 'aria-hidden': 'true' }, '›')),
  h('strong', { class: 'tile-value' }, fromPaise(line.paise)),
  h('span', { class: 'tile-note' }, entriesLabel(line.count)),
  h('span', { class: `tile-note ${cls}` }, note));

const bars = (title, lines, total, when, see) => h('section', { class: 'card stat' },
  h('h3', {}, title),
  lines.length ? lines.map(l => h('button', { type: 'button', class: 'bar-row', onclick: see(l) },
    h('span', { class: 'bar-label' }, h('span', {}, l.label), h('span', { class: 'bar-sum' }, fromPaise(l.paise), h('span', { class: 'go', 'aria-hidden': 'true' }, ' ›'))),
    h('span', { class: 'bar' }, h('span', { class: 'bar-fill', style: `width:${total ? (l.paise / total) * 100 : 0}%` })),
    h('span', { class: 'bar-note' }, `${entriesLabel(l.count)} · ${total ? Math.round((l.paise / total) * 100) : 0}% · ${changeNote(l, when)}`)))
    : h('p', { class: 'empty' }, 'No spending this month.'));
