// What the Stats screen shows, for a month and the one before it. Pure functions, no DOM or database.
// android/core/.../Stats.kt has the same and more, and golden.json compares the two. Sums are whole paise.
// Card bills and transfers are not spending, so they are left out.
import { flowOf, flows, paise } from './accounts.js';
import { NONE, totalOf, merchantOf, KINDS } from './filter.js';

// Each line is { key, label, paise, count, before, filter }: before is the same in the month before, and filter
// (see js/filter.js) finds the entries it is made of.
export function statsOf({ now, before, categories, methods }) {
  const cat = new Map(categories.map(c => [c.id, c])), pm = new Map(methods.map(m => [m.id, m]));
  const flow = t => flowOf(t, cat.get(t.category_id));
  const [sums, sumsBefore] = [now, before].map(rows => flows(rows, id => cat.get(id)));
  const of = (rows, kind) => rows.filter(t => KINDS[kind].flows.includes(flow(t)));
  const line = kind => ({ key: kind, label: KINDS[kind].label, paise: totalOf(kind, sums), count: of(now, kind).length, before: totalOf(kind, sumsBefore), filter: { kind } });

  // One line for each key, the largest first. keys(t): [[key, label]], where key is null for entries that have none
  const lines = (kind, field, keys) => {
    const add = rows => {
      const all = new Map();
      for (const t of rows) for (const [key, label] of keys(t)) {
        const l = all.get(key) ?? { key, label, paise: 0, count: 0 };
        l.paise += paise(t.amount); l.count++;
        all.set(key, l);
      }
      return all;
    };
    const then = add(of(before, kind));
    return [...add(of(now, kind)).values()].map(l => ({ ...l, before: then.get(l.key)?.paise ?? 0, filter: { kind, [field]: l.key ?? NONE } })).sort(largest);
  };
  const byMethod = none => t => [[pm.get(t.payment_method_id)?.id ?? null, pm.get(t.payment_method_id)?.name ?? none]];
  const tags = t => [...new Map((t.tags || []).map(x => [x.toLowerCase(), `#${x}`]).reverse())].reverse();   // "Home" and "home" are one

  return {
    entries: now.length, spent: line('spent'), received: line('received'), net: line('net'),
    parts: ['income', 'people', 'refund', 'cashback'].map(line).filter(l => l.count),
    byCategory: lines('spent', 'category', t => [[cat.get(t.category_id)?.id ?? null, cat.get(t.category_id)?.name ?? 'No category']]),
    byMethod: lines('spent', 'method', byMethod('No method')),
    byMerchant: lines('spent', 'merchant', t => [[merchantOf(t), t.merchant || 'No merchant']]),
    byTag: lines('spent', 'tag', tags),
    cashbackByMethod: lines('cashback', 'method', byMethod('No card')),
  };
}

// The sums of one account in a month: [{ label, paise, came, filter }]. `state` is one of overview().accounts.
export function accountSums({ account, side, month: m }) {
  const card = side === 'owe', back = m.refund + m.cashback;
  return [
    ['Spent', m.spent, { kind: 'spent' }], ['Income', m.income, { kind: 'income' }, true], ['From people', m.people, { kind: 'people' }, true],
    ['Refunds', m.refund, { kind: 'refund' }, true], ['Cashback', m.cashback, { kind: 'cashback' }, true],
    [card ? 'Bills you paid' : 'Card bills received', m.billIn, { kind: 'bill', direction: 'credit' }, true], [card ? 'Card bills paid from it' : 'Card bills', m.billOut, { kind: 'bill', direction: 'debit' }],
    ['Transfers in', m.movedIn, { kind: 'moved', direction: 'credit' }, true], ['Transfers out', m.movedOut, { kind: 'moved', direction: 'debit' }],
    ['Spent after refunds and cashback', back && m.spent - back, { kind: 'net' }],
  ].map(([label, paise, filter, came = false]) => ({ label, paise, came, filter: { ...filter, account: account.id } }))
    .filter(l => l.paise || l.filter.kind === 'spent' || (l.filter.kind === 'net' && back));
}

const largest = (a, b) => b.paise - a.paise || (a.label.toLowerCase() < b.label.toLowerCase() ? -1 : a.label.toLowerCase() > b.label.toLowerCase() ? 1 : 0);
