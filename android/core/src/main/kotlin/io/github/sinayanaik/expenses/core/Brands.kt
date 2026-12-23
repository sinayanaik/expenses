package io.github.sinayanaik.expenses.core

import java.util.Locale

// Shops and services by the words in their name on a bank SMS: "MAKEMYTRIPINDIAPAYU" is MakeMyTrip, "FLIPKART PA" is Flipkart.
// The same table as js/parser/brands.js, which explains how it is written. golden.json compares the two.

private val BRANDS: Map<String, Map<String, String>> = mapOf(
    "Groceries" to mapOf(
        "Zepto" to "zepto", "Blinkit" to "blinkit|grofers", "BigBasket" to "bigbasket|big basket", "Swiggy Instamart" to "swiggy instamart|swiggyinstamart|instamart",
        "DMart" to "=dmart|avenue supermart", "JioMart" to "jiomart", "Mother Dairy" to "mother dairy|motherdairy", "Country Delight" to "country delight",
    ),
    "Food & dining" to mapOf(
        "Swiggy" to "swiggy", "Zomato" to "zomato", "Domino's" to "dominos|domino s", "McDonald's" to "mcdonald", "Starbucks" to "starbucks", "KFC" to "=kfc",
        "EatSure" to "eatsure", "Burger King" to "burger king", "Pizza Hut" to "pizza hut", "Haldiram's" to "haldiram",
    ),
    "Shopping" to mapOf(
        "Amazon Pay" to "amazon pay|amazonpay", "Amazon" to "amazon", "Flipkart" to "flipkart", "Myntra" to "myntra", "Ajio" to "=ajio", "Meesho" to "meesho", "Nykaa" to "nykaa",
        "Croma" to "=croma", "Decathlon" to "decathlon", "Lenskart" to "lenskart", "Tata CLiQ" to "tata cliq|tatacliq",
    ),
    "Transport" to mapOf(
        "Uber" to "=uber|uberindia", "Ola" to "=ola|olacabs|ola cabs", "Rapido" to "rapido", "IRCTC" to "irctc", "DMRC" to "dmrc", "FASTag" to "fastag",
        "Namma Yatri" to "namma yatri",
    ),
    "Fuel" to mapOf(
        "Indian Oil" to "indian oil|indianoil|iocl", "HP Petrol" to "hpcl|hindustan petroleum", "Bharat Petroleum" to "bpcl|bharat petroleum", "Shell" to "=shell",
    ),
    "Bills & utilities" to mapOf(
        "Airtel" to "airtel", "Jio" to "=jio|reliance jio", "Vi" to "vodafone|=vi mobile", "BSNL" to "=bsnl", "BSES" to "=bses", "Tata Power" to "tata power|tatapower",
        "ACT Fibernet" to "act fibernet|actfibernet", "Tata Play" to "tata play|tatasky|tata sky", "Indane" to "=indane", "LIC" to "=lic|lic of india",
    ),
    "Subscriptions" to mapOf(
        "Netflix" to "netflix", "Spotify" to "spotify", "JioHotstar" to "hotstar", "Prime Video" to "prime video|primevideo", "YouTube" to "youtube",
        "Google Play" to "google play|googleplay", "Apple" to "apple com bill|apple services",
    ),
    "Entertainment" to mapOf(
        "BookMyShow" to "bookmyshow|book my show", "PVR INOX" to "=pvr|=inox",
    ),
    "Health" to mapOf(
        "Apollo" to "=apollo|apollo pharmacy|apollopharmacy", "PharmEasy" to "pharmeasy", "Tata 1mg" to "1mg", "Netmeds" to "netmeds", "Practo" to "practo",
    ),
    "Travel" to mapOf(
        "MakeMyTrip" to "makemytrip", "Goibibo" to "goibibo", "IndiGo" to "=indigo", "Air India" to "air india|airindia", "OYO" to "=oyo|oyorooms", "Airbnb" to "airbnb",
        "redBus" to "redbus", "Cleartrip" to "cleartrip", "ixigo" to "ixigo", "Agoda" to "agoda", "Booking.com" to "booking com|bookingcom",
    ),
)

/** Words that say what kind of place it is, without naming one: the name stays as it is. */
private val PLACES = mapOf(
    "Groceries" to "kirana|supermarket|super market|grocer|=dairy",
    "Food & dining" to "restaurant|=cafe|bakery|biryani|sweets|=dhaba|canteen",
    "Transport" to "=metro",
    "Fuel" to "petrol pump|filling station|petroleum",
    "Bills & utilities" to "electricity|gas service|=gas agency|broadband",
    "Health" to "pharmacy|medical store|=medicos|hospital|=clinic|diagnostics",
)

/** [name] is null when only the kind of place is known. [word] with [whole] counts only as a word of its own. */
data class Brand(val name: String?, val category: String, internal val word: String, private val whole: Boolean) {
    internal val search = if (whole) " $word " else word
}

private fun words(text: String, name: String?, category: String) = text.split('|').map { Brand(name, category, it.removePrefix("="), it.startsWith("=")) }

private val WORDS = (BRANDS.flatMap { (category, names) -> names.flatMap { (name, text) -> words(text, name, category) } } +
    PLACES.flatMap { (category, text) -> words(text, null, category) }).sortedByDescending { it.word.length }

private val NOT_ALNUM = js("""[^a-z0-9]+""")

/** The shop that a name on an SMS stands for, or null. Of a UPI address only what is before the @ counts: 9876543210@airtel is a person. */
fun brandOf(text: String?): Brand? {
    if (text.isNullOrEmpty()) return null
    val plain = " " + text.substringBefore('@').lowercase(Locale.ROOT).replace(NOT_ALNUM, " ").jsTrim() + " "
    return WORDS.firstOrNull { it.search in plain }
}
