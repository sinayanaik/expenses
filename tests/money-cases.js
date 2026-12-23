// A small ledger that both apps have to add up and export the same way: tests/money-check.js checks the answers here,
// and tests/export-golden.mjs hands them to the Android tests.
export const TODAY = '2026-11-05', MONTH = '2026-11';
export const dayInIndia = iso => new Date(iso).toLocaleDateString('en-CA', { timeZone: 'Asia/Kolkata' });

export const CATEGORIES = [
  ['food', 'Food & dining', 'expense'], ['shop', 'Shopping', 'expense'], ['pay', 'Salary', 'income'], ['back', 'Refunds', 'income'],
  ['cash', 'Rewards', 'income', 'Cashback'],                     // renamed: the role stays
  ['bill', 'Card bill payment', 'transfer', 'Card bill payment'], ['move', 'Transfers', 'transfer'],
  ['kin', 'Friends', 'income', 'From people'],
].map(([id, name, kind, icon = null]) => ({ id, name, kind, icon, sort_order: 0, deleted_at: null }));

const method = (id, name, type, more = {}) => ({ id, name, type, bank: null, last4: null, keywords: [], is_default: false, archived: false, deleted_at: null,
  balance: null, balance_at: null, credit_limit: null, bill_day: null, pays_from: null, ...more });

export const METHODS = [
  method('hdfc', 'HDFC Account ••4321', 'bank_account', { balance: 50000.5, balance_at: '2026-11-01T10:00:00.000Z' }),
  method('card', 'SBI Credit Card', 'credit_card', { balance: 1200, balance_at: '2026-10-31T20:00:00.000Z', credit_limit: 60000, bill_day: 31 }),   // 1 Nov in India
  method('debit', 'HDFC Debit Card ••3344', 'debit_card', { pays_from: 'hdfc' }),
  method('upi', 'PhonePe', 'upi', { pays_from: 'gone' }),        // its account was deleted: it stands for itself
  method('cash', 'Cash', 'cash'),
  method('old', 'Closed card', 'credit_card', { archived: true, balance: 10, balance_at: '2026-01-01T00:00:00.000Z' }),
  method('gone', 'Old bank', 'bank_account', { deleted_at: '2026-10-01T00:00:00.000Z', balance: 9, balance_at: '2026-01-01T00:00:00.000Z' }),
  method('over', 'Paid too much', 'credit_card', { balance: 100, balance_at: '2026-11-01T00:00:00.000Z' }),
];

const entry = (id, occurred_on, direction, amount, payment_method_id, category_id, more = {}) => ({ id, amount, direction, occurred_on, merchant: null, merchant_key: null,
  payment_method_id, category_id, notes: null, tags: [], source: 'sms', raw_sms: null, ref_no: null, created_at: `${occurred_on}T12:00:00.000Z`, ...more });

export const ROWS = [
  entry('a', '2026-11-01', 'debit', 100.1, 'hdfc', 'food', { created_at: '2026-11-01T09:00:00.000Z', merchant: 'Before the balance' }),
  entry('b', '2026-11-01', 'debit', 200.2, 'hdfc', 'food', { created_at: '2026-11-01T11:00:00.1+00:00', merchant: 'After it, the same day' }),
  entry('c', '2026-11-02', 'debit', 1002, 'card', 'shop', { merchant: 'Tea, "hot"', tags: ['a', 'b'], notes: 'two\nlines', source: 'manual' }),
  entry('d', '2026-11-03', 'credit', 50, 'card', 'cash', { merchant: '=HYPERLINK("http://x")', raw_sms: 'Rs.50.00 cashback\u200b credited\r\nto your card \u202e\ufffd ₹' }),
  entry('e', '2026-11-03', 'credit', 799, 'card', 'shop', { merchant: 'MYNTRA', raw_sms: 'आपके खाते में ₹799 \ud83d\ude00 \ud83d' }),
  entry('f', '2026-11-04', 'debit', 4500, 'hdfc', 'bill', { merchant: 'CRED Club', ref_no: '529812345678' }),
  entry('g', '2026-11-04', 'credit', 4500, 'card', 'bill'),
  entry('h', '2026-11-04', 'debit', 60.05, 'debit', 'food', { merchant: 'CHAI POINT', raw_sms: '-Rs 60.05 spent' }),
  entry('i', '2026-11-05', 'credit', 82000, 'hdfc', 'pay', { merchant: 'Acme Ltd' }),
  entry('j', '2026-11-05', 'debit', 500, 'hdfc', 'move', { source: 'import' }),
  entry('k', '2026-11-05', 'credit', 500, 'cash', 'move'),
  entry('l', '2026-11-05', 'credit', 20, 'upi', 'back'),
  entry('m', '2026-10-31', 'debit', 0.29, 'card', null, { merchant: 'Last cycle' }),
  entry('n', '2026-11-05', 'credit', 300, 'over', null),
  entry('o', '2026-11-05', 'debit', 7, null, 'deleted'),
  entry('p', '2026-11-05', 'credit', 600, 'hdfc', 'kin', { merchant: 'ASHA RAO' }),
];

export const CYCLES = [[15, '2026-11-15'], [15, '2026-11-16'], [31, '2026-11-05'], [31, '2026-11-30'], [31, '2026-12-01'], [30, '2027-02-28'], [30, '2027-03-01'], [1, '2026-01-01'], [1, '2026-12-31'], [29, '2028-02-29']];
