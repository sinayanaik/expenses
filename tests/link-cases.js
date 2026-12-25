// Totals that open their entries: tests/link-check.js checks here that each one opens exactly what it was added up from,
// and tests/export-golden.mjs hands the answers to the Android tests.
import { statsOf, accountSums } from '../js/stats.js';
import { overview } from '../js/accounts.js';
import { ALL, filterOf } from '../js/filter.js';
import { TODAY, CATEGORIES, METHODS, ROWS, REFUND_ROWS, dayInIndia } from './money-cases.js';

const more = (id, occurred_on, direction, amount, payment_method_id, category_id, rest = {}) => ({ id, amount, direction, occurred_on, merchant: null, merchant_key: null, payment_method_id, category_id,
  notes: null, tags: [], source: 'sms', raw_sms: null, ref_no: null, created_at: `${occurred_on}T12:00:00.000Z`, ...rest });

export const LINK_ROWS = [...ROWS, ...REFUND_ROWS.map(t => ({ ...t, id: `r ${t.id}` })),
  more('l1', '2026-11-06', 'debit', 10.1, 'debit', 'food', { merchant: 'Chai Point', merchant_key: 'chai point', tags: ['Home', 'home', 'tea'] }),
  more('l2', '2026-11-07', 'debit', 20.2, 'gone', 'food', { merchant: 'CHAI POINT 2', merchant_key: 'chai point', tags: ['HOME'], notes: 'with Ravi' }),       // from an account that was deleted
  more('l3', '2026-11-08', 'credit', 30, 'gone', 'cash'), more('l4', '2026-11-08', 'credit', 5, 'upi', 'deleted'),
  more('l5', '2026-10-06', 'debit', 7.7, 'debit', 'food', { merchant: 'Chai Point', merchant_key: 'chai point', tags: ['tea'] }),
  more('l6', '2026-10-07', 'credit', 9, 'card', 'cash'), more('l7', '2026-11-30', 'debit', 0.1, 'card', 'deleted', { merchant: 'Only a name' }),
  more('l8', '2026-11-30', 'credit', 250, 'debit', 'bill'), more('l9', '2026-11-30', 'debit', 90, 'card', 'move'),
];

export const MONTHS = [['2026-11', '2026-10'], ['2026-10', '2026-09'], ['2026-08', '2026-07']];      // each with the one before

const live = rows => rows.filter(m => !m.deleted_at);
export const LINK_KNOWN = { categories: live(CATEGORIES), methods: live(METHODS) };
export const inMonth = (rows, month) => rows.filter(t => t.occurred_on.startsWith(month));

// Every line that can be tapped, with the ids of the entries it opens
export function linkedLines(month, before) {
  const now = inMonth(LINK_ROWS, month), opens = l => ({ ...l, filter: { ...ALL, ...l.filter }, ids: now.filter(filterOf(l.filter, LINK_KNOWN)).map(t => t.id) });
  const s = statsOf({ now, before: inMonth(LINK_ROWS, before), ...LINK_KNOWN });
  const accounts = overview({ methods: METHODS, categories: CATEGORIES, rows: LINK_ROWS, month, today: TODAY, dayOf: dayInIndia }).accounts;
  return {
    month, before,
    stats: { spent: opens(s.spent), received: opens(s.received), net: opens(s.net), parts: s.parts.map(opens),
      byCategory: s.byCategory.map(opens), byMethod: s.byMethod.map(opens), byMerchant: s.byMerchant.map(opens), byTag: s.byTag.map(opens), cashbackByMethod: s.cashbackByMethod.map(opens) },
    accounts: accounts.map(a => ({ id: a.account.id, sums: accountSums(a).map(opens) })),
  };
}
