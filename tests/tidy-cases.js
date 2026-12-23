// What tests/tidy-check.js and the Android tests (through golden.json) tidy up. All names and numbers are made up.
const cat = (id, name, kind = 'expense', sort_order = 0, extra = {}) => ({ id, name, kind, sort_order, icon: null, deleted_at: null, ...extra });

// As a phone has it that has been in use since the first version
const OLD_NAMES = ['Groceries', 'Food & dining', 'Shopping', 'Transport', 'Fuel', 'Rent', 'Bills & utilities', 'Subscriptions', 'Entertainment',
  'Health', 'Travel', 'Education', 'Personal care', 'Gifts'];
export const OLD_LIST = [
  ...OLD_NAMES.map((name, i) => cat('c-' + name.toLowerCase().split(' ')[0], name, 'expense', i)),
  cat('c-transfers', 'Transfers', 'transfer', 14), cat('c-salary', 'Salary', 'income', 15), cat('c-refunds', 'Refunds', 'income', 16),
  cat('c-cashback', 'Cashback', 'income', 17, { icon: 'Cashback' }), cat('c-bill', 'Card bill payment', 'transfer', 18, { icon: 'Card bill payment' }),
  cat('c-people', 'From people', 'income', 16, { icon: 'From people' }), cat('c-own', 'Living expenses', 'expense', 20),
];

export const LISTS = {
  'everything as it was': OLD_LIST,
  'some renamed or deleted by you': OLD_LIST.map(c => ({ ...c, ...({
    'c-fuel': { name: 'Petrol' }, 'c-transport': { deleted_at: '2026-10-01' }, 'c-entertainment': { deleted_at: '2026-10-01' }, 'c-gifts': { kind: 'income' } })[c.id] })),
  'you have an Other of your own': [...OLD_LIST, cat('c-other', 'other', 'expense', 21), cat('c-bills', 'Bills', 'expense', 22)],
  'only one to move': [cat('a', 'Fuel', 'expense', 4), cat('b', 'Groceries', 'expense', 0)],
  'already short': [cat('a', 'Groceries'), cat('b', 'Transport'), cat('c', 'Pets')],
};

const pm = (id, extra) => ({ id, name: id, type: 'bank_account', bank: null, last4: null, keywords: [], is_default: false, balance: null, balance_at: null,
  credit_limit: null, bill_day: null, pays_from: null, ...extra });
export const PAIRS = [
  [pm('new', { bank: 'Slice', last4: '2468' }), pm('mine', { name: 'slice', balance: '1500', balance_at: '2026-10-01T10:00:00Z', keywords: ['mini'] })],
  [pm('new', { bank: 'HDFC', last4: '1111', keywords: ['mini', 'hdfcbk'], is_default: true, balance: '20', balance_at: '2026-11-01T10:00:00Z' }), pm('mine', { bank: 'HDFC', last4: '4321', keywords: ['mini'] })],
  [pm('new', { type: 'credit_card', last4: '7788', bill_day: 5, credit_limit: '50000', pays_from: 'mine' }), pm('mine', { type: 'credit_card', last4: '7788', pays_from: 'savings' })],
];

const tx = (id, raw_sms, merchant, merchant_key, category_id, extra = {}) =>
  ({ id, raw_sms, merchant, merchant_key, category_id, direction: 'debit', amount: '100', occurred_on: '2026-10-20', ref_no: null, deleted_at: null, ...extra });
const UPI_OUT = 'Sent Rs.250.00 from HDFC Bank A/c XX4321 on 20-10-26 to VPA ravi77@okaxis (UPI 612345670001). Not you? Call 18002586161';
const FROM_PERSON = 'Rs.4000.00 credited to HDFC Bank A/c XX4321 on 21-10-26 from VPA meera9@okicici (UPI 612345670002)';
const FROM_COMPANY = 'INR 30,000.00 credited to HDFC Bank A/c XX4321 on 01-10-26 by NEFT from ACME STEEL LIMITED. Ref CITIN00612345678';
const LOAN = 'INR 20,000.00 credited to HDFC Bank A/c XX4321 on 02-10-26 by NEFT from GOODWILL FINANCE LIMITED. Ref CITIN00612345679';
const CARD_PAID = 'Payment of Rs.4,500.00 received towards your SBI Credit Card ending 1046 on 27/10/26.';
export const ENTRIES = [
  tx('person in', FROM_PERSON, 'VPA meera9@okicici (UPI 612345670002)', 'vpa meera9', 'c-salary', { direction: 'credit' }),
  tx('person out', UPI_OUT, 'ravi77@okaxis', 'ravi77', 'c-salary'),
  tx('named by you', UPI_OUT, 'Ravi, for the tent', 'ravi', 'c-own'),
  tx('company', FROM_COMPANY, 'ACME STEEL LIMITED', 'acme steel', 'c-salary', { direction: 'credit' }),
  tx('loan', LOAN, 'GOODWILL FINANCE LIMITED', 'goodwill finance', 'c-salary', { direction: 'credit' }),
  tx('loan you sorted', LOAN, 'GOODWILL FINANCE LIMITED', 'goodwill finance', 'c-own', { direction: 'credit' }),
  tx('card bill', CARD_PAID, null, null, 'c-salary', { direction: 'credit' }),
  tx('no category yet', 'Rs.99.00 spent on your SBI Credit Card ending 1046 at ZEPTO MARKETPLACE PVT LTD on 22/10/26.', 'ZEPTO MARKETPLACE PVT LTD', 'zepto marketplace', null),
  tx('category you chose', 'Rs.99.00 spent on your SBI Credit Card ending 1046 at ZEPTO MARKETPLACE PVT LTD on 22/10/26.', 'ZEPTO MARKETPLACE PVT LTD', 'zepto marketplace', 'c-shopping'),
  tx('number you typed', UPI_OUT, 'Ravi', 'ravi', 'c-own', { ref_no: 'TENT-1' }),
  tx('by hand', null, 'ZEPTO MARKETPLACE', 'zepto marketplace', 'c-salary'),
  tx('deleted', UPI_OUT, 'ravi77@okaxis', 'ravi77', 'c-salary', { deleted_at: '2026-10-21' }),
];
const rule = (id, merchant_key, category_id) => ({ id, merchant_key, category_id, payment_method_id: null, deleted_at: null });
export const RULES = [rule('r-meera', 'vpa meera9', 'c-salary'), rule('r-ravi', 'ravi77', 'c-salary'), rule('r-acme', 'acme steel', 'c-salary'),
  rule('r-loan', 'goodwill finance', 'c-salary'), rule('r-chai', 'chai point', 'c-food')];
