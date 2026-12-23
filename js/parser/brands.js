// Shops and services by the words in their name on a bank SMS: "MAKEMYTRIPINDIAPAYU" is MakeMyTrip, "FLIPKART PA" is Flipkart.
// So one shop has one name, and you teach the app its category once.
//
// category -> { shown name: words }. Words are separated by |, and the longest word found wins.
// = in front: only as a whole word, for short ones that are part of other words ("ola" in "Kolar").
// The categories are the detailed ones. With the shorter list, categoryFor() in resolve.js takes the one that has it.
// android/core/.../Brands.kt has the same table, and golden.json compares the two.
export const BRANDS = {
  'Groceries': {
    'Zepto': 'zepto', 'Blinkit': 'blinkit|grofers', 'BigBasket': 'bigbasket|big basket', 'Swiggy Instamart': 'swiggy instamart|swiggyinstamart|instamart',
    'DMart': '=dmart|avenue supermart', 'JioMart': 'jiomart', 'Mother Dairy': 'mother dairy|motherdairy', 'Country Delight': 'country delight',
  },
  'Food & dining': {
    'Swiggy': 'swiggy', 'Zomato': 'zomato', "Domino's": 'dominos|domino s', "McDonald's": 'mcdonald', 'Starbucks': 'starbucks', 'KFC': '=kfc',
    'EatSure': 'eatsure', 'Burger King': 'burger king', 'Pizza Hut': 'pizza hut', "Haldiram's": 'haldiram',
  },
  'Shopping': {
    'Amazon Pay': 'amazon pay|amazonpay', 'Amazon': 'amazon', 'Flipkart': 'flipkart', 'Myntra': 'myntra', 'Ajio': '=ajio', 'Meesho': 'meesho',
    'Nykaa': 'nykaa', 'Croma': '=croma', 'Decathlon': 'decathlon', 'Lenskart': 'lenskart', 'Tata CLiQ': 'tata cliq|tatacliq',
  },
  'Transport': {
    'Uber': '=uber|uberindia', 'Ola': '=ola|olacabs|ola cabs', 'Rapido': 'rapido', 'IRCTC': 'irctc', 'DMRC': 'dmrc', 'FASTag': 'fastag', 'Namma Yatri': 'namma yatri',
  },
  'Fuel': { 'Indian Oil': 'indian oil|indianoil|iocl', 'HP Petrol': 'hpcl|hindustan petroleum', 'Bharat Petroleum': 'bpcl|bharat petroleum', 'Shell': '=shell' },
  'Bills & utilities': {
    'Airtel': 'airtel', 'Jio': '=jio|reliance jio', 'Vi': 'vodafone|=vi mobile', 'BSNL': '=bsnl', 'BSES': '=bses', 'Tata Power': 'tata power|tatapower',
    'ACT Fibernet': 'act fibernet|actfibernet', 'Tata Play': 'tata play|tatasky|tata sky', 'Indane': '=indane', 'LIC': '=lic|lic of india',
  },
  'Subscriptions': {
    'Netflix': 'netflix', 'Spotify': 'spotify', 'JioHotstar': 'hotstar', 'Prime Video': 'prime video|primevideo', 'YouTube': 'youtube', 'Google Play': 'google play|googleplay', 'Apple': 'apple com bill|apple services',
  },
  'Entertainment': { 'BookMyShow': 'bookmyshow|book my show', 'PVR INOX': '=pvr|=inox' },
  'Health': { 'Apollo': '=apollo|apollo pharmacy|apollopharmacy', 'PharmEasy': 'pharmeasy', 'Tata 1mg': '1mg', 'Netmeds': 'netmeds', 'Practo': 'practo' },
  'Travel': {
    'MakeMyTrip': 'makemytrip', 'Goibibo': 'goibibo', 'IndiGo': '=indigo', 'Air India': 'air india|airindia', 'OYO': '=oyo|oyorooms', 'Airbnb': 'airbnb',
    'redBus': 'redbus', 'Cleartrip': 'cleartrip', 'ixigo': 'ixigo', 'Agoda': 'agoda', 'Booking.com': 'booking com|bookingcom',
  },
};

// Words that say what kind of place it is, without naming one: the name stays as it is
export const PLACES = {
  'Groceries': 'kirana|supermarket|super market|grocer|=dairy',
  'Food & dining': 'restaurant|=cafe|bakery|biryani|sweets|=dhaba|canteen',
  'Transport': '=metro',
  'Fuel': 'petrol pump|filling station|petroleum',
  'Bills & utilities': 'electricity|gas service|=gas agency|broadband',
  'Health': 'pharmacy|medical store|=medicos|hospital|=clinic|diagnostics',
};

const plain = name => ` ${name.split('@')[0].toLowerCase().replace(/[^a-z0-9]+/g, ' ').trim()} `;
const longest = (a, b) => b.word.length - a.word.length;
const wordList = (text, rest) => text.split('|').map(w => ({ word: w.replace('=', ''), whole: w.startsWith('='), ...rest }));

const WORDS = [
  ...Object.entries(BRANDS).flatMap(([category, names]) => Object.entries(names).flatMap(([name, words]) => wordList(words, { name, category }))),
  ...Object.entries(PLACES).flatMap(([category, words]) => wordList(words, { name: null, category })),
].sort(longest);

// { name, category } of the shop that a name on an SMS stands for, or null. name is null when only the kind of place is known.
// Of a UPI address only what is before the @ counts: 9876543210@airtel is a person.
export function brandOf(text) {
  if (!text) return null;
  const t = plain(text);
  return WORDS.find(w => t.includes(w.whole ? ` ${w.word} ` : w.word)) ?? null;
}
