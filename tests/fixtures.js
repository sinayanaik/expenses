// Real-world bank SMS samples and the fields the parser should pull out.
// When a new SMS parses wrong: paste it here with what you expected, fix the
// regex in js/parser/parse.js, and rerun tests/parser.html (or `node tests/run.mjs`).
//
// `expect` lists only the fields worth checking; anything left out is ignored.
// `category` is the suggested category name; `notTxn: true` means the parser
// must warn instead of producing a draft.

export const FIXTURES = [
  {
    name: 'SBI credit card at ZEPTO',
    sms: 'Rs.1,002.00 spent on your SBI Credit Card ending 1046 at ZEPTO on 26/10/26. Trxn. not done by you? Report at https://sbicard.com/Dispute',
    expect: { amount: 1002, direction: 'debit', date: '2026-10-26', bank: 'SBI', instrumentType: 'credit_card', last4: '1046',
              merchant: 'Zepto', category: 'Groceries', method: 'SBI Credit Card', methodIsNew: false },
  },
  {
    name: 'HDFC UPI to SWIGGY',
    sms: 'Sent Rs.250.00 From HDFC Bank A/C *4321 To SWIGGY On 25/10/26 Ref 529812345678 Not You? Call 18002586161/SMS BLOCK UPI to 7308080808',
    expect: { amount: 250, direction: 'debit', date: '2026-10-25', bank: 'HDFC', instrumentType: 'bank_account', last4: '4321',
              viaUpi: true, merchant: 'Swiggy', ref: '529812345678', category: 'Food & dining', methodIsNew: true },
  },
  {
    name: 'SBI account UPI to BLINKIT',
    sms: 'Dear UPI user A/C X5678 debited by 120.00 on date 24Oct26 trf to BLINKIT Refno 429876543210. If not u? call 1800111109. -SBI',
    expect: { amount: 120, direction: 'debit', date: '2026-10-24', bank: 'SBI', instrumentType: 'bank_account', last4: '5678',
              viaUpi: true, merchant: 'Blinkit', ref: '429876543210', category: 'Groceries', methodIsNew: true },
  },
  {
    name: 'ICICI card at AMAZON PAY IN',
    sms: 'INR 3,499.00 spent on ICICI Bank Card XX9012 on 23-Oct-26 at AMAZON PAY IN. Avl Lmt: INR 1,23,456.00. To dispute, call 18001080/SMS BLOCK 9012 to 9215676766',
    expect: { amount: 3499, direction: 'debit', date: '2026-10-23', bank: 'ICICI', instrumentType: 'credit_card', last4: '9012',
              merchant: 'Amazon Pay', merchantKey: 'amazon pay', category: 'Shopping', methodIsNew: true },
  },
  {
    name: 'Axis account credit from a person',
    sms: 'Your A/c XX7788 is credited with Rs.5,000.00 on 22-10-26 by UPI from RAHUL KUMAR. UPI Ref 123456789012 -Axis Bank',
    expect: { amount: 5000, direction: 'credit', date: '2026-10-22', bank: 'Axis', instrumentType: 'bank_account', last4: '7788',
              viaUpi: true, merchant: 'RAHUL KUMAR', ref: '123456789012', category: 'From people', categorySource: 'guess' },
  },
  {
    name: 'OTP is not a transaction',
    sms: '123456 is your OTP for txn of Rs.500.00 at FLIPKART on your HDFC Bank card ending 1234. Do not share it with anyone.',
    expect: { amount: 500, notTxn: true },
  },
  {
    name: 'Learned rule beats the built-in map',
    sms: 'Rs.640.00 spent on your SBI Credit Card ending 1046 at SWIGGY INSTAMART on 21/10/26.',
    rules: [{ merchant_key: 'swiggy instamart', category: 'Food & dining' }],
    expect: { amount: 640, merchant: 'Swiggy Instamart', merchantKey: 'swiggy instamart', category: 'Food & dining', categorySource: 'learned' },
  },
  {
    name: 'Longest keyword wins (instamart is groceries)',
    sms: 'Rs.410.00 spent on your SBI Credit Card ending 1046 at SWIGGY INSTAMART on 20/10/26.',
    expect: { merchant: 'Swiggy Instamart', category: 'Groceries', categorySource: 'built-in' },
  },
  {
    name: 'UPI to a VPA',
    sms: 'Rs 349.00 debited from A/c XX4321 to VPA zomato@icici on 19-10-2026. UPI Ref No 512345678901. -HDFC Bank',
    expect: { amount: 349, date: '2026-10-19', bank: 'HDFC', last4: '4321', merchant: 'Zomato', merchantKey: 'zomato',
              ref: '512345678901', category: 'Food & dining' },
  },
  {
    name: 'Refund is a credit',
    sms: 'Refund of Rs.799.00 from MYNTRA has been credited to your ICICI Bank Card XX9012 on 18-Oct-26.',
    expect: { amount: 799, direction: 'credit', last4: '9012', merchant: 'Myntra', category: 'Shopping' },
  },
  {
    name: 'Credit with no known merchant guesses Refunds',
    sms: 'Rs.150.00 reversed and credited to your A/c XX7788 on 17/10/26. -Axis Bank',
    expect: { amount: 150, direction: 'credit', category: 'Refunds', categorySource: 'guess' },
  },
  {
    name: 'Bill reminder is not a transaction',
    sms: 'Your SBI Card statement is generated. Total amt due Rs.12,345.00, min amt due Rs.620.00. Payment due date 05/11/26.',
    expect: { notTxn: true },
  },
  {
    name: 'Cashback on a card is not salary',
    sms: 'Rs.50.00 cashback credited to your SBI Credit Card ending 1046 on 27/10/26.',
    expect: { amount: 50, direction: 'credit', merchant: null, merchantKey: null, category: 'Cashback', method: 'SBI Credit Card', notTxn: false },
  },
  {
    name: 'Cashback from a shop you know is not shopping',
    sms: 'Cashback of Rs.25.00 from AMAZON PAY credited to your HDFC Bank A/c XX4321 on 27-10-26.',
    rules: [{ merchant_key: 'amazon pay', category: 'Shopping' }],
    expect: { amount: 25, direction: 'credit', merchant: 'Amazon Pay', category: 'Cashback', bank: 'HDFC', last4: '4321' },
  },
  {
    name: 'A payment that also earned cashback is a payment',
    sms: 'Paid Rs.500.00 to ZOMATO from HDFC Bank A/c XX4321 on 27-10-26. Cashback of Rs.10.00 received. UPI Ref 529812345679',
    expect: { amount: 500, direction: 'debit', category: 'Food & dining' },
  },
  {
    name: 'Money received with an offer for cashback is not cashback',
    sms: 'Rs.500.00 received in your Kotak Bank A/c XX4455 from priya.k@okaxis on 28-10-26. Get Rs.50 cashback on your next recharge.',
    expect: { amount: 500, direction: 'credit', merchant: 'priya.k@okaxis', category: 'From people', categorySource: 'guess' },
  },
  {
    name: 'Refund for a purchase is money in',
    sms: 'Refund of Rs.799.00 for your purchase at MYNTRA has been credited to your ICICI Bank Card XX9012 on 18-Oct-26.',
    expect: { amount: 799, direction: 'credit', merchant: 'Myntra', merchantKey: 'myntra', last4: '9012', category: 'Shopping' },
  },
  {
    name: 'Card bill, as the card tells it',
    sms: 'Payment of Rs.4,500.00 received towards your SBI Credit Card ending 1046 on 27/10/26.',
    expect: { amount: 4500, direction: 'credit', merchant: null, method: 'SBI Credit Card', category: 'Card bill payment', notTxn: false },
  },
  {
    name: 'Card bill without a card number, and with the limit that is left',
    sms: 'We have received payment of Rs.4,500.00 via UPI & the same has been credited to your SBI Credit Card. Your available limit is Rs.55,000.00.',
    expect: { amount: 4500, direction: 'credit', last4: null, method: 'SBI Credit Card', methodIsNew: false, category: 'Card bill payment', notTxn: false },
  },
  {
    name: 'Card bill, as the account that paid tells it',
    sms: 'Rs.4,500.00 debited from HDFC Bank A/c XX4321 on 27-10-26 towards SBI Card XX1046. Ref 529812345678',
    expect: { amount: 4500, direction: 'debit', bank: 'HDFC', instrumentType: 'bank_account', last4: '4321', method: 'HDFC Account ••4321', category: 'Card bill payment' },
  },
  {
    name: 'Card bill through CRED',
    sms: 'Sent Rs.4500.00 From HDFC Bank A/C *4321 To CRED Club On 25/10/26 Ref 529812345678',
    expect: { amount: 4500, direction: 'debit', merchant: 'CRED Club', category: 'Card bill payment', categorySource: 'built-in' },
  },
  {
    name: 'What you taught it about CRED counts more',
    sms: 'Sent Rs.900.00 From HDFC Bank A/C *4321 To CRED Club On 25/10/26 Ref 529812345670',
    rules: [{ merchant_key: 'cred club', category: 'Transport' }],
    expect: { amount: 900, category: 'Transport', categorySource: 'learned' },
  },
  {
    name: 'A purchase on a credit card is never a card bill',
    sms: 'Rs.250.00 spent on your SBI Credit Card ending 1046 at CREDENCE CAFE on 26/10/26 by credit card payment.',
    expect: { amount: 250, direction: 'debit', category: 'Food & dining', method: 'SBI Credit Card' },
  },
  {
    name: 'An alert about the limit is still an alert',
    sms: 'Dear Customer, your available limit is Rs.55,000.00 on SBI Credit Card ending 1046.',
    expect: { notTxn: true },
  },

  // ---- The wording of messages that people really got. Names, numbers and amounts are invented. ----
  {
    name: 'A name without its VPA and UPI number, and money from a person',
    sms: 'Credit Alert! Rs.250.00 credited to HDFC Bank A/c XX4321 on 01-12-26 from VPA *asha21@okicici (UPI 612345678901)',
    expect: { amount: 250, direction: 'credit', merchant: 'asha21@okicici', merchantKey: 'asha21', ref: '612345678901', category: 'From people', categorySource: 'guess' },
  },
  {
    name: 'NEFT from a company: its name, not the time, and salary',
    sms: 'INR 40000.00 credited to Axis Bank A/c XX7788 on 02-12-26 at 17:06:09 IST. Ref: NEFT/CITIN00612345678/ACMETECH.View bal: https://example.com/bal',
    expect: { amount: 40000, direction: 'credit', bank: 'Axis', last4: '7788', merchant: 'ACMETECH', ref: 'CITIN00612345678', category: 'Salary', categorySource: 'guess' },
  },
  {
    name: 'NEFT from a person is not salary',
    sms: 'INR 900.00 credited to Axis Bank A/c XX7788 on 02-12-26 at 17:06:09 IST. Ref: NEFT/CITIN00612345679/MEENA K IYER.View bal: https://example.com/bal',
    expect: { merchant: 'MEENA K IYER', category: 'From people' },
  },
  {
    name: 'The bank slice, with the balance that is left',
    sms: 'Rs. 7,000 received in slice A/c xx2468 on 02-Dec-26 from MOHAN LAL via UPI (Ref ID: 612345678902). Avl. Bal. Rs. 7,125.50 - slice',
    expect: { amount: 7000, direction: 'credit', bank: 'slice', last4: '2468', merchant: 'MOHAN LAL', ref: '612345678902', balance: 7125.5, category: 'From people' },
  },
  {
    name: 'Money to a person is not salary, even when it came from them once',
    sms: 'Rs. 7,000 sent from a/c xx2468 on 02-Dec-26 to MOHAN LAL (UPI Ref: 612345678903). Not you? Call 08012345678 - slice',
    rules: [{ merchant_key: 'mohan lal', category: 'Salary' }],
    expect: { direction: 'debit', bank: 'slice', last4: '2468', merchant: 'MOHAN LAL', ref: '612345678903', category: null, categorySource: null },
  },
  {
    name: 'An old rule that calls a person salary no longer counts',
    sms: 'Rs. 500 received in slice A/c xx2468 on 03-Dec-26 from MOHAN LAL via UPI (Ref ID: 612345678904). Avl. Bal. Rs. 7,625.50 - slice',
    rules: [{ merchant_key: 'mohan lal', category: 'Salary' }],
    expect: { category: 'From people', categorySource: 'guess' },
  },
  {
    name: 'What you taught it about money in has a rule of its own',
    sms: 'Rs. 500 received in slice A/c xx2468 on 03-Dec-26 from MOHAN LAL via UPI (Ref ID: 612345678905). Avl. Bal. Rs. 7,625.50 - slice',
    rules: [{ merchant_key: 'mohan lal', category: 'Food & dining' }, { merchant_key: '+mohan lal', category: 'Salary' }],
    expect: { category: 'Salary', categorySource: 'learned' },
  },
  {
    name: 'Card bill received by an Axis card',
    sms: 'Payment of INR 8222.50 has been received towards your Axis Bank Credit Card XX3040 on 03-12-26 - Axis Bank',
    expect: { direction: 'credit', bank: 'Axis', last4: '3040', merchant: null, category: 'Card bill payment' },
  },
  {
    name: 'Card bill received by an AU card',
    sms: 'Thank you AU Bank Credit Cardholder! Payment of INR 5,000.00 was credited to your Card xx6789 on 03/12/2026. -AU Bank',
    expect: { direction: 'credit', bank: 'AU', last4: '6789', merchant: null, category: 'Card bill payment' },
  },
  {
    name: 'A shop has one name, and a limit is not a balance',
    sms: 'Spent INR 1537 using Axis Bank Credit Card no. XX3040 on 04-12-26 19:02:05 IST at FLIPKART PA. Avl limit: INR 185911. Not you? SMS BLOCK 3040 to +919876543210.',
    expect: { amount: 1537, bank: 'Axis', instrumentType: 'credit_card', last4: '3040', merchant: 'Flipkart', merchantKey: 'flipkart', balance: null, category: 'Shopping' },
  },
  {
    name: 'A rule learned under the old name of a shop still counts',
    sms: 'Spent INR 99 using Axis Bank Credit Card no. XX3040 on 04-12-26 19:02:05 IST at FLIPKART PA. Avl limit: INR 185911. Not you? SMS BLOCK 3040 to +919876543210.',
    rules: [{ merchant_key: 'flipkart pa', category: 'Groceries' }],
    expect: { merchantKey: 'flipkart', category: 'Groceries', categorySource: 'learned' },
  },
  {
    name: 'A reversed payment says when it was paid',
    sms: 'Rs.4,560.00 has been credited to your credit card ending with 1046 as reversal of UPI trxn. dated 08-12-26 at MEENASTORES (UPI Ref No. 612345678906) - SBI Card',
    expect: { amount: 4560, direction: 'credit', bank: 'SBI', merchant: 'MEENASTORES', ref: '612345678906', category: 'Refunds' },
  },
  {
    name: 'A reversed payment to a shop you know',
    sms: 'Rs.2,730.00 has been credited to your credit card ending with 1046 as reversal of UPI trxn. dated 09-12-26 at AirbnbPaymentsIndia (UPI Ref No. 612345678907) - SBI Card',
    expect: { direction: 'credit', merchant: 'Airbnb', merchantKey: 'airbnb', category: 'Travel' },
  },
  {
    name: 'Cashback on a card with the name of a shop',
    sms: 'Congratulations! Cashback of INR 365 has been credited to your Axis Bank Flipkart Credit Card XX3040 towards your last month spends - Axis Bank',
    expect: { direction: 'credit', bank: 'Axis', last4: '3040', merchant: null, category: 'Cashback' },
  },
  {
    name: 'IMPS from a lender: you decide what it is',
    sms: 'Received! INR 20,000.00 in HDFC Bank A/c xx4321 On 11-12-26 For IMPS -ACMEFINANCELIMITED- 612345678908 Avl bal INR 32,196.36',
    expect: { direction: 'credit', bank: 'HDFC', last4: '4321', merchant: 'ACMEFINANCELIMITED', ref: '612345678908', balance: 32196.36, category: null },
  },
  {
    name: 'The shop, not the number to call',
    sms: 'ICICI Bank Credit Card XX9012 debited for INR 299.00 on 17-Dec-26 for UPI-612345678909-Youtube. To dispute call 18001080/SMS BLOCK 9012 to 9215676766',
    expect: { amount: 299, direction: 'debit', bank: 'ICICI', last4: '9012', merchant: 'YouTube', ref: '612345678909', category: 'Bills' },
  },
  {
    name: 'A name without the date behind it',
    sms: 'UPI Mandate: Sent Rs.704.20 from HDFC Bank A/c 4321 To AIRTEL PAYMENTS BANK L 20/12/26 Ref 612345678910 Not You? Call 18002586161/SMS BLOCK UPI to 7308080808',
    expect: { amount: 704.2, date: '2026-12-20', merchant: 'Airtel', ref: '612345678910', category: 'Bills', last4: '4321', bank: 'HDFC' },
  },
  {
    name: 'A shop inside a longer name',
    sms: 'Rs.4,714.00 spent on your SBI Credit Card ending with 1046 at MAKEMYTRIPINDIAPAYU on 13-12-26 via UPI (Ref No. 612345678911). Trxn. not done by you? Report at https://sbicard.com/Dispute',
    expect: { merchant: 'MakeMyTrip', merchantKey: 'makemytrip', ref: '612345678911', category: 'Travel' },
  },
  {
    name: 'A short shop name inside another word is not that shop',
    sms: 'Sent Rs.80.00 From HDFC Bank A/C *4321 To KOLAR STORES On 20/12/26 Ref 612345678912 Not You? Call 18002586161/SMS BLOCK UPI to 7308080808',
    expect: { merchant: 'KOLAR STORES', category: null },
  },
  {
    name: 'The bank of your account, not the one that is paid',
    sms: 'Rs 500.00 debited from A/c XX5678 on 20-12-26 to ICICI PRUDENTIAL. UPI Ref 612345678913 -Canara Bank',
    expect: { bank: 'Canara', last4: '5678', merchant: 'ICICI PRUDENTIAL' },
  },
  {
    name: 'A refund to your account names who sent it, not the account',
    sms: 'Rs.3000.00 refunded to HDFC Bank A/c XX4321 on 20-12-26 by VPA stays@okaxis (UPI 612345678914)',
    expect: { direction: 'credit', bank: 'HDFC', last4: '4321', merchant: 'stays@okaxis', ref: '612345678914' },
  },
  {
    name: 'Your own account is never the shop',
    sms: 'Rs 310.00 reversed to HDFC Bank A/c XX4321 for failed txn on 20-12-26. Ref 612345678915',
    expect: { direction: 'credit', bank: 'HDFC', last4: '4321', merchant: null, category: 'Refunds' },
  },
];

// Categories and payment methods the resolve step is tested against
export const TEST_CATEGORIES = ['Groceries', 'Food & dining', 'Shopping', 'Transport', 'Salary', 'Refunds', 'Cashback', 'Card bill payment', 'From people', 'Travel', 'Bills']
  .map((name, i) => ({ id: `cat-${i}`, name, kind: { Salary: 'income', Refunds: 'income', Cashback: 'income', 'From people': 'income', 'Card bill payment': 'transfer' }[name] ?? 'expense' }));

export const TEST_METHODS = [
  { id: 'pm-sbi', name: 'SBI Credit Card', type: 'credit_card', bank: 'SBI', last4: '1046', keywords: [] },
];
