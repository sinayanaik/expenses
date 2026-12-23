// Reminders as Indian banks, shops and lenders write them, with invented numbers. Received on 2026-12-20.
export const RECEIVED = '2026-12-20';
const card = (amount, more) => ({ kind: 'card', payee: 'SBI Credit Card', amount, due_on: '2027-01-05', last4: '1046', ...more });
const autopay = (payee, amount, more) => ({ kind: 'autopay', payee, amount, due_on: '2026-12-28', ...more });
const bill = (payee, amount, due_on, more) => ({ kind: 'bill', payee, amount, due_on, ...more });
const loan = (payee, amount, more) => ({ kind: 'loan', payee, amount, due_on: '2027-01-05', ...more });

export const REMINDER_SMS = [
  ['Your SBI Credit Card ending 1046 statement is generated. Total Amt Due: Rs.12,345.00, Min Amt Due: Rs.617.25, payable by 05-01-27.', card(12345, { min_amount: 617.25 })],
  ['E-statement of SBI Credit Card ending XX1046 dated 15/12/2026 has been mailed. Min Amount Due Rs 617. Total Amount Due Rs 12345.50. Pay by 05/01/2027.', card(12345.5, { min_amount: 617 })],
  ['Dear Customer, payment of your HDFC Bank Credit Card XX5521 is due on 05-Jan-27. Total due as on 15-Dec-26: Rs.8,200.00. Minimum due: Rs.410.00. Ignore if already paid. -HDFC Bank',
    { kind: 'card', payee: 'HDFC Credit Card', amount: 8200, min_amount: 410, due_on: '2027-01-05', last4: '5521' }],
  ['Reminder: Your ICICI Bank Credit Card XX9012 bill of INR 4,560 is due tomorrow. Pay now to avoid late charges.', { kind: 'card', payee: 'ICICI Credit Card', amount: 4560, min_amount: null, due_on: '2026-12-21', last4: '9012' }],
  ['Amount due on your Axis Bank Credit Card XX7788 is overdue. Total due Rs 3,100. Please pay immediately.', { kind: 'card', payee: 'Axis Credit Card', amount: 3100, due_on: '2026-12-20', last4: '7788', sure: false }],
  ['Your Kotak Credit Card x2211 total due INR 9,870.00 / min due INR 494.00 will be auto-debited on 05-01-2027 from your account.', { kind: 'card', payee: 'Kotak Credit Card', amount: 9870, min_amount: 494, due_on: '2027-01-05', last4: '2211' }],
  ['Rs.649.00 will be debited from your HDFC Bank A/c XX4321 on 28-12-26 for NETFLIX UPI AutoPay. Not you? Call 18001234567', autopay('Netflix', 649, { bank: 'HDFC', last4: '4321' })],
  ['E-Mandate! Rs.199.00 will be deducted on 28/12/26 for Google Play mandate UMN 5c1f@okhdfcbank. Maintain sufficient balance -HDFC Bank', autopay('Google Play', 199, { bank: 'HDFC', last4: null })],
  ['Dear Customer, INR 119 will be charged on your ICICI Bank Credit Card XX9012 on 28-Dec-26 towards Spotify India as per your standing instruction.', autopay('Spotify', 119, { bank: 'ICICI', last4: '9012' })],
  ['UPI AutoPay: payment of Rs 299 to SUNRISE GYM is scheduled on 28 Dec 2026. Keep enough balance in SBI A/c XX5678.', autopay('SUNRISE GYM', 299, { bank: 'SBI', last4: '5678' })],
  ['Your YouTube Premium membership will renew on Dec 28, 2026 and Rs.149 will be debited tomorrow or later.', autopay('YouTube', 149)],
  ['Your Airtel postpaid bill of Rs.589.82 is due on 28-12-26. Pay at airtel.in/pay. Ignore if already paid.', bill('Airtel', 589.82, '2026-12-28')],
  ['BESCOM: Your electricity bill of Rs 1,240 for Dec is due on 30/12/2026. Pay on time to avoid disconnection.', bill('BESCOM', 1240, '2026-12-30')],
  ['Dear Customer, premium of Rs.12,500.00 for policy 123456789 is due on 02/01/2027. Pay online. -LIC of India', bill('LIC', 12500, '2027-01-02')],
  ['Your water bill of Rs. 340 is payable by 31 Dec. Use the city app to pay.', bill('Water', 340, '2026-12-31')],
  ['Reminder! School fees of Rs 15,000 is unpaid. Last date: 24-Dec-2026. -GREEN VALLEY SCHOOL', bill('GREEN VALLEY SCHOOL', 15000, '2026-12-24')],
  ['ACT Fibernet bill of Rs.1,061 is due in 3 days. Pay using the app.', bill('ACT Fibernet', 1061, '2026-12-23')],
  ['Your EMI of Rs.5,430.00 for HDFC Bank Loan A/c XX3344 is due on 05-01-27. Please keep sufficient balance.', loan('HDFC loan', 5430, { last4: '3344' })],
  ['Dear Customer, EMI Rs 3,200 of your Bajaj Finserv personal loan is due on 05/01/2027. We have not received your payment yet.', loan('Bajaj Finserv loan', 3200, { last4: null })],
  ['Rs 8,000 will be debited from your A/c XX4321 on 05-Jan-27 towards loan instalment. -Kotak Bank', loan('Kotak loan', 8000, { last4: null })],
  ['Your Tata Power bill of Rs.910 was due on 15-12-26 and is overdue. Kindly pay.', bill('Tata Power', 910, '2026-12-15')],
];

// These name a sum, but nothing is to be paid later: done already, a code, an offer, somebody asking
export const NOT_REMINDERS = [
  'Payment of Rs.4,500.00 received on your SBI Credit Card ending 1046 on 20-12-26. Total due was Rs.4,500.00, due date 05-01-27.',
  'Rs.5,430.00 debited from A/c XX4321 on 20-12-26 towards EMI due on 20-12-26. Avl bal Rs.10,000.00',
  '123456 is the OTP for your payment of Rs.589 to Airtel due on 28-12-26. Do not share it.',
  'Get Rs.500 cashback when you pay your electricity bill due on 28-12-26 with our app!',
  'RAVI has requested money: Rs.300 on GPay. Due today.',
  'Your SBI Credit Card ending 1046 statement is ready. Total Amt Due: Rs.0.00, due date 05-01-27.',
  'SBI Credit Card 1046: Total Amt Due Rs.250.00 Cr. Due date 05-01-27. No payment needed.',
  'AutoPay of Rs.649 for Netflix due on 20-12-26 failed due to insufficient balance.',
  'You are eligible for a pre-approved loan of Rs.5,00,000. No EMI due till 05-01-27. Apply now',
  'Your Airtel bill of Rs.589 has been paid on 20-12-26. Next bill is due on 28-01-27.',
  'Your Jio plan of Rs.299 expires on 28-12-26. Recharge now.',
  'Your payment of Rs.200 was delayed due to a technical issue on 20-12-26.',
];

// ---- What is still open ----

const method = (id, name, type, more) => ({ id, name, type, bank: null, last4: null, keywords: [], archived: false, deleted_at: null, ...more });
export const R_METHODS = [
  method('sbi', 'My SBI card', 'credit_card', { bank: 'SBI', last4: '1046' }), method('icici', 'ICICI card', 'credit_card', { bank: 'ICICI', last4: '9012' }),
  method('hdfc', 'HDFC savings', 'bank_account', { bank: 'HDFC', last4: '4321' }),
];
export const R_CATEGORIES = [{ id: 'bills', name: 'Bills', kind: 'expense', icon: null }, { id: 'cardbill', name: 'Card bill payment', kind: 'transfer', icon: 'Card bill payment' },
  { id: 'food', name: 'Food & dining', kind: 'expense', icon: null }];
export const R_TODAY = '2027-01-02';

const reminder = (id, kind, payee, amount, due_on, more) => ({ id, kind, payee, payee_key: kind === 'card' ? null : payee.toLowerCase(), amount, min_amount: null, due_on,
  bank: null, last4: null, raw_sms: null, done_at: null, created_at: '2026-12-16T06:00:00.000Z', deleted_at: null, ...more });
const entry = (id, occurred_on, direction, amount, payment_method_id, category_id, merchant_key = null) => ({ id, occurred_on, direction, amount, payment_method_id, category_id, merchant: merchant_key,
  merchant_key, tags: [], notes: null, source: 'sms', raw_sms: null, ref_no: null, created_at: `${occurred_on}T07:00:00.000Z`, deleted_at: null });
const sbi = { bank: 'SBI', last4: '1046' }, icici = { bank: 'ICICI', last4: '9012' };

export const REMINDERS = [
  reminder('last bill', 'card', 'SBI Credit Card', 9000, '2026-12-05', { ...sbi, created_at: '2026-11-16T06:00:00.000Z' }),         // in the next one now
  reminder('part paid', 'card', 'SBI Credit Card', 12345, '2027-01-05', { ...sbi, min_amount: 617 }),
  reminder('paid from savings', 'card', 'ICICI Credit Card', 4560, '2027-01-04', icici),
  reminder('only a minimum', 'card', 'Axis Credit Card', null, '2027-01-08', { bank: 'Axis', last4: '7788', min_amount: 200 }),
  reminder('airtel', 'bill', 'Airtel', 589.82, '2026-12-28'),
  reminder('late', 'bill', 'BESCOM', 1240, '2026-12-30'),
  reminder('gas part', 'bill', 'Indane', 1000, '2027-01-03'),
  reminder('with a fee', 'bill', 'Jio', 299, '2027-01-03'),
  reminder('emi', 'loan', 'HDFC loan', 5430, '2027-01-05', { last4: '3344' }),
  reminder('emi before', 'loan', 'HDFC loan', 5430, '2026-12-05', { last4: '3344', created_at: '2026-11-30T06:00:00.000Z' }),         // still to be paid
  reminder('netflix', 'autopay', 'Netflix', 649, '2027-01-02', { bank: 'HDFC', last4: '4321' }),
  reminder('gym one', 'autopay', 'Gym', 299, '2027-01-01'), reminder('gym two', 'autopay', 'Spotify', 299, '2027-01-01'),             // one payment for one of them
  reminder('never came', 'autopay', 'Google Play', 199, '2026-12-28'),
  reminder('by hand', 'bill', 'Rent', 15000, '2027-01-01', { done_at: '2027-01-01T05:00:00.000Z' }),
  reminder('removed', 'bill', 'Water', 340, '2027-01-03', { deleted_at: '2027-01-01T05:00:00.000Z' }),
  reminder('long ago', 'bill', 'School', 100, '2026-11-01'),
];
export const R_ROWS = [
  entry('e0', '2026-12-04', 'credit', 9000, 'sbi', 'cardbill'), entry('e1', '2026-12-20', 'credit', 5000, 'sbi', 'cardbill'), entry('e2', '2027-01-01', 'credit', 345.5, 'sbi', 'cardbill'),
  entry('e3', '2027-01-02', 'debit', 4560, 'hdfc', 'cardbill', 'cred'), entry('e4', '2026-12-26', 'debit', 589.82, 'hdfc', 'bills', 'airtel'),
  entry('e5', '2026-12-20', 'debit', 400, 'hdfc', 'bills', 'indane'), entry('e6', '2027-01-02', 'debit', 304, 'hdfc', null, 'jio'),
  entry('e7', '2027-01-01', 'debit', 299, 'hdfc', 'food', 'cafe'), entry('e8', '2026-12-10', 'debit', 1240, 'hdfc', 'food', 'dinner'),        // too early for the bill of 30 Dec
];

// A message again: [what is here, what comes, what changes in it]
const again = (more, sure = true) => ({ ...reminder('x', 'bill', 'Airtel', 589.82, '2026-12-28'), sure, ...more });
export const AGAIN = [
  [again(), again({ amount: 620 })], [again(), again()], [again({ done_at: '2026-12-27T05:00:00.000Z' }), again({ amount: 620 })],
  [again({ amount: 600, raw_sms: REMINDER_SMS[11][0] }), again({ amount: 620 })],                                        // you corrected it
  [again(), again({ due_on: '2027-01-10' }, false)], [again(), again({ due_on: '2027-01-28' })], [again(), again({ payee_key: 'jio' })],
  [{ ...reminder('y', 'loan', 'HDFC loan', 5430, '2027-01-05', { last4: '3344' }) }, { ...reminder('z', 'loan', 'Loan', 5430, '2027-01-05'), sure: true }],
];
