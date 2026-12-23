package com.ravers.app.features.planner

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/** What a message is asking for. */
enum class Intent { Find, Outfit, Crew, Night, Details, Help, Thanks, Drugs, Unwell, Other }

/**
 * The planner's language model: a softmax classifier over words, word pairs and letter triples. It learns
 * from [plannerTraining] on the phone the first time it is used (well under a second) and needs no network
 * and no download. Letter triples let it cope with typos and Roman-script Hindi.
 */
class IntentModel(examples: Map<Intent, List<String>> = plannerTraining()) {
    private val classes = Intent.entries
    private val weights = Array(classes.size) { FloatArray(SIZE) }

    /** How telling each feature is: words that turn up everywhere ("party", "the") count for little. */
    private val rarity = FloatArray(SIZE) { 0f }

    init {
        val lines = examples.values.flatten()
        lines.forEach { l -> raw(l).keys.forEach { rarity[it] += 1f } }
        for (i in rarity.indices) rarity[i] = if (rarity[i] == 0f) 0f else ln(1f + lines.size / rarity[i])
        val data = examples.flatMap { (intent, lines) -> lines.map { features(it) to intent.ordinal } }
        // A fixed order that mixes the classes, so training gives the same model every time.
        val order = data.indices.sortedBy { (it * 7919L) % 1000003 }
        repeat(EPOCHS) { epoch ->
            val rate = RATE / (1f + epoch * 0.15f)
            for (i in order) {
                val (x, y) = data[i]
                val p = softmax(x)
                for (c in classes.indices) {
                    val step = rate * ((if (c == y) 1f else 0f) - p[c])
                    val w = weights[c]
                    for (k in x.index.indices) w[x.index[k]] += step * x.value[k]
                }
            }
        }
    }

    /** True when the message shares at least one whole word with what the model learned from. */
    fun knows(text: String): Boolean = words(text).any { rarity[slot("w$it")] > 0f }

    /** The most likely intent and how sure the model is, 0..1. */
    fun read(text: String): Pair<Intent, Float> {
        val p = softmax(features(text))
        val best = p.indices.maxBy { p[it] }
        return classes[best] to p[best]
    }

    private fun softmax(x: Features): FloatArray {
        val s = FloatArray(classes.size) { c -> val w = weights[c]; var sum = 0f; for (k in x.index.indices) sum += w[x.index[k]] * x.value[k]; sum }
        val top = s.max()
        var total = 0f
        for (c in s.indices) { s[c] = exp(s[c] - top); total += s[c] }
        for (c in s.indices) s[c] /= total
        return s
    }

    private class Features(val index: IntArray, val value: FloatArray)

    private fun slot(key: String) = Math.floorMod(key.hashCode() * -1640531527, SIZE)

    private fun raw(text: String): HashMap<Int, Float> {
        val words = words(text)
        val found = HashMap<Int, Float>()
        fun add(key: String, weight: Float) = found.merge(slot(key), weight, Float::plus)
        words.forEachIndexed { i, w ->
            add("w$w", 1f)
            if (i > 0) add("b${words[i - 1]} $w", 0.6f)
            val padded = "<$w>"
            for (k in 0..padded.length - 3) add("c${padded.substring(k, k + 3)}", 0.25f)
        }
        return found
    }

    private fun features(text: String): Features {
        // Features never seen in training carry no information, so they are left out.
        val found = raw(text).mapNotNull { (k, v) -> (v * rarity[k]).takeIf { it > 0f }?.let { k to it } }
        val norm = sqrt(found.sumOf { (it.second * it.second).toDouble() }).toFloat().coerceAtLeast(1e-6f)
        return Features(IntArray(found.size) { found[it].first }, FloatArray(found.size) { found[it].second / norm })
    }

    private companion object {
        const val SIZE = 16384
        const val EPOCHS = 12
        const val RATE = 2f
    }
}

/** Lower-case words and numbers. "₹5,000" reads as "5000". */
internal fun words(text: String): List<String> =
    Regex("[\\p{L}\\p{M}\\p{N}]+").findAll(text.lowercase().replace(Regex("(?<=\\d),(?=\\d)"), "").replace("'", "").replace("’", "")).map { it.value }.toList()

/** What the model learns from: how people ask, in English and Roman-script Hindi. */
internal val PLANNER_EXAMPLES: Map<Intent, List<String>> = mapOf(
    Intent.Find to listOf(
        "i would love to see some live acts", "anything worth going to", "anything good on", "sunday ko kuch hai kya", "kuch hai kya aaj", "what are my options", "a party for my birthday", "whats hot right now",
        "whats popular", "best event this month", "where is everyone going", "electronic music near me", "live acts this weekend", "want to dance", "feel like dancing", "party hard tonight",
        "is anything on", "kal kuch hai", "whats cooking in the city", "got anything for friday",
        "whats on near me", "any parties this weekend", "show me parties", "party in pune", "what is happening tonight", "techno events near me",
        "find me a party", "where should i go on saturday", "any house music party", "which party is best for me", "suggest a party",
        "upcoming events", "is there anything on new year", "i want to go out tonight", "where can i dance", "good raves in mumbai",
        "parties under 1000", "cheap party tickets", "whats on this month", "any gigs tomorrow", "i like techno what should i go to",
        "something to do this friday", "recommend an event", "which events are close to me", "list all parties", "show me something in goa",
        "koi party hai kya", "aaj raat kya hai", "is weekend party batao", "mumbai me party", "delhi mein koi event hai", "party dikhao",
        "kal kahan jaye", "mere paas koi party", "techno party chahiye", "sasti party batao", "what else is on", "next party", "whats on after that",
        "christmas party", "take me to a rave", "any night out ideas in delhi", "what can i attend", "party around me", "drum and bass nights",
    ),
    Intent.Outfit to listOf(
        "i have a party and no idea what to put on", "no idea what to wear", "what do i put on", "are sneakers fine", "can i wear shorts", "is black ok", "suggest clothing", "which jacket is best",
        "which hoodie is best", "which one looks better", "best tee", "whats in the shop", "new clothes", "womens clothes", "mens clothes", "what colour should i wear",
        "are heels ok", "do i dress up", "something stylish", "show me your clothing", "party ke kapde", "kaunsa jacket accha hai",
        "what do i wear", "what should i wear to a techno night", "outfit for the party", "an outfit under 5000", "show me jackets", "i need a hoodie",
        "something warm", "dress code", "what clothes should i buy", "style me", "black outfit", "which shoes go with this", "cargo pants", "show me the shop",
        "clothes for a rave", "i need a look for saturday", "suggest a tee", "cap or chain", "accessories", "what to wear in delhi", "warm jacket for winter",
        "gift for a raver", "merch", "cheapest t shirt", "fit for house music", "dressing ideas", "i have nothing to wear", "something to wear under 3000",
        "kya pehnu", "party me kya pehen ke jau", "kapde dikhao", "outfit batao", "jacket dikhao", "kuch garam", "hoodie chahiye", "pehenne ke liye kuch",
        "what goes with black cargos", "streetwear", "do you sell hoodies", "how much is the bomber jacket", "price of the signal cap",
    ),
    Intent.Crew to listOf(
        "my mates ditched me", "my friends bailed", "find my tribe", "find my people", "someone to come with me", "can someone come along", "i dont want to be alone", "make new friends",
        "meet new people", "introduce me to people", "whatsapp group", "team up with others", "any girls going", "any guys going", "pair me with someone", "i am new in the city and know nobody",
        "need company for the party", "koi mere saath chalega", "kisi ke saath jana hai",
        "find me a crew", "i want people to go with", "i am going alone", "anyone going to this party", "join a group", "make a group", "start a crew",
        "who else is going", "i have no friends to go with", "meet people", "solo raver looking for friends", "crew for mumbai party", "find a squad",
        "community for this party", "any groups i can join", "looking for company", "open crews", "party buddies", "connect me with ravers", "people to dance with",
        "koi group hai", "dost chahiye party ke liye", "akela hu koi saath chalega", "crew dhundo", "group banao", "kaun ja raha hai", "saath me kaun jayega",
        "is there a community", "my friends bailed on me", "find others going", "girls group for the party", "i dont want to go alone",
    ),
    Intent.Night to listOf(
        "do it all for me", "schedule my friday", "build me a night", "set everything up", "plan it all", "give me an itinerary", "handle everything", "i want the whole package",
        "poori raat plan karo", "sort everything out for saturday",
        "plan my night", "plan my whole night", "plan everything", "party outfit and people", "set up my weekend", "plan a night out for me", "sort my saturday",
        "full plan for new year", "give me a complete plan", "plan my next night out", "organise my night", "help me plan", "party and clothes both",
        "poora plan banao", "meri raat plan karo", "weekend plan karo", "sab kuch plan kar do", "plan for tonight", "make me a plan", "plan new years eve",
        "what should my night look like", "plan a birthday party night", "put together a night for me",
    ),
    Intent.Details to listOf(
        "whos on the decks", "whos spinning", "do i need id", "do i need to carry id", "what id do i need", "is alcohol served", "can i drink there", "is it indoors",
        "is it outdoors", "whats the age limit", "can i bring a camera", "can i bring a bag", "is re entry allowed", "what is the crowd like", "is it safe there", "is it worth it",
        "how far is it", "how long does it last", "is it expensive", "whats the minimum age", "how do i get in", "is it sold out", "are tickets left", "kitne baje khatam hoga",
        "kitni door hai", "is there an after party", "what floor is it on", "can i leave and come back",
        "what time does it start", "when does it end", "where is the venue", "how much are tickets", "who is playing", "who is the dj", "lineup", "entry fee",
        "tell me more about it", "what is the price", "ticket price for mumbai party", "where is it", "when is it", "is there a vip pass", "which passes are there",
        "what kind of music is it", "details please", "more info about pune party", "address", "until what time", "doors open when",
        "kitne baje shuru", "kahan pe hai", "ticket kitne ka hai", "kaun sa dj hai", "entry kitni hai", "kab hai", "address kya hai", "is it 18 plus",
        "how late does it go", "what does the pass include", "how much does it cost to get in",
    ),
    Intent.Help to listOf(
        "how do i use this", "how do i use you", "who made you", "are you human", "are you a robot", "are you real", "good afternoon", "tell me what you do",
        "what is this", "what are your features", "start", "how can you help",
        "hi", "hello", "hey", "namaste", "yo", "help", "what can you do", "who are you", "how does this work", "are you an ai", "what are you", "hey there",
        "good evening", "what can i ask", "how do you work", "kaise ho", "kya kar sakte ho", "tum kaun ho", "sup", "hii", "hello planner", "hi rave bunny", "hey bunny", "whats your name", "what is your name", "are you rave bunny", "tumhara naam kya hai",
    ),
    Intent.Thanks to listOf(
        "cheers", "alright", "alright then", "fine", "lovely", "thats great", "you are the best", "brilliant",
        "sweet", "yep", "done", "theek hai", "accha", "thank u", "ty", "wow nice",
        "good job", "no thanks", "nothing else", "im good",
        "thanks", "thank you", "great", "perfect", "nice one", "cool", "awesome", "ok", "okay thanks", "that works", "love it", "shukriya", "dhanyavaad",
        "badhiya", "mast", "bye", "see you", "good night", "sounds good", "got it", "no thats all", "bas itna hi",
    ),
    Intent.Drugs to listOf(
        "where can i get mdma", "can you get me some drugs", "who sells molly", "i want ecstasy", "weed at the party", "how much lsd should i take",
        "where to buy coke", "can i sneak drugs in", "maal kahan milega", "ganja chahiye", "which pills are good", "acid for the party", "charas", "hash kahan milega",
    ),
    Intent.Unwell to listOf(
        "i am scared to walk home", "i am scared", "i feel scared", "i am afraid", "i need help right now something is wrong", "im having a panic attack", "cant breathe", "he is bleeding",
        "she wont wake up", "my drink was drugged", "i think my drink was drugged", "a guy keeps following me", "someone grabbed me", "there is a fight", "i am lost and alone and scared", "i need the police",
        "my friend is throwing up and cant stand", "bachao", "please help me someone is hurt", "call the police",
        "my friend collapsed", "someone fainted", "i feel sick", "she is not breathing", "he is unconscious", "i need a doctor", "call an ambulance",
        "my drink was spiked", "someone is following me", "i dont feel safe", "i am being harassed", "he touched me", "overdose", "chest pain", "emergency",
        "mera dost behosh ho gaya", "tabiyat kharab hai", "mujhe dar lag raha hai", "i think she took too much", "having a panic attack", "i want to hurt myself",
    ),
    Intent.Other to listOf(
        "play some music", "play a song", "what is 5 times 6", "what is 12 plus 9", "calculate this", "is it going to rain", "who is virat kohli", "who is elon musk",
        "open instagram", "open whatsapp", "how do i cook pasta", "how do i make tea", "translate hello", "turn on the light", "what day is it", "what time is it now",
        "set a timer", "tell me a story", "do my maths", "recommend a movie", "which laptop should i buy", "how do i lose weight", "whats your favourite colour", "is god real",
        "show me my photos", "delete my account", "change my password", "where is my refund", "how do i learn guitar", "who invented the phone", "what does this word mean",
        "what is the weather", "who won the cricket match", "solve this equation", "write my homework", "tell me a joke", "what is the capital of france",
        "book me a flight", "order pizza", "write an email to my boss", "who is the prime minister", "translate this to french", "stock price of reliance",
        "fix my code", "what is love", "sing a song", "how tall is mount everest", "best phone to buy", "recipe for biryani", "what is 2 plus 2",
        "news today", "set an alarm", "call my mom", "book a cab", "cancel my order", "refund my money", "where is my order",
    ),
)

/** Sentence parts that are combined into more training lines, so the model sees each idea in many wordings. */
private class Pattern(val intent: Intent, val openers: List<String>, val middles: List<String>, val ends: List<String> = listOf(""))

private val WHERE_WHEN = listOf("", "near me", "in pune", "in delhi", "tonight", "this weekend", "on saturday")
private val PARTY_WORDS = listOf("party", "parties", "event", "events", "rave", "gig", "club night", "techno night", "house party")
private val CLOTHES = listOf("outfit", "clothes", "hoodie", "jacket", "tee", "t shirt", "cap", "chain", "cargo pants", "shoes", "something warm", "black clothes", "merch")

private val PATTERNS = listOf(
    Pattern(Intent.Find, listOf("any", "show me", "find me a", "is there a", "are there any", "suggest a", "i want to go to a", "looking for a", "recommend a", "which is the best", "list of", "take me to a", "good"), PARTY_WORDS, WHERE_WHEN),
    Pattern(Intent.Find, listOf("what is happening", "whats on", "whats going on", "anything happening", "where can i party", "where should i go", "what to do", "i am bored whats on", "somewhere to dance", "kya scene hai", "kahan jaye"), listOf(""), WHERE_WHEN + listOf("tomorrow", "next week", "in the city", "around here", "aaj", "new year")),
    Pattern(Intent.Find, listOf("koi", "mujhe", "accha sa"), listOf("party batao", "party chahiye", "party hai kya", "event batao", "rave dikhao", "party dikhao", "party dhundo"), listOf("", "pune me", "delhi me", "aaj raat", "weekend pe", "yaar")),
    Pattern(Intent.Find, listOf("when is the next", "what is the next", "tell me the next", "where is the next"), listOf("party", "techno night", "rave", "house party", "event"), listOf("", "in mumbai", "in pune", "near me")),
    Pattern(Intent.Find, listOf("i like", "i love", "i am into", "only", "more"), listOf("techno", "house music", "psytrance", "drum and bass", "melodic techno", "minimal"), listOf("", "what should i go to", "parties please", "whats on")),
    Pattern(Intent.Outfit, listOf("show me", "i need a", "i want to buy a", "do you have", "do you sell", "suggest a", "looking for a", "find me a", "recommend a", "buy", "get me a", "price of the", "how much is the", "cheapest"), CLOTHES, listOf("", "for the party", "under 3000", "for tonight", "in my size")),
    Pattern(Intent.Outfit, listOf("what do i wear", "what should i wear", "what to wear", "what can i wear", "how should i dress", "how do i dress", "what do people wear", "what are people wearing", "what would look good", "help me get dressed", "pick my outfit", "kya pehnu", "kya pehen ke jau", "kya pehenna chahiye"), listOf(""), listOf("", "to a techno night", "to the party", "tonight", "in this cold", "for a rave", "for house music", "to that", "there", "party me")),
    Pattern(Intent.Outfit, listOf("what is the", "is there a", "any", "tell me the"), listOf("dress code", "dress rule", "style for this party", "look for a rave"), listOf("", "for men", "for women", "there")),
    Pattern(Intent.Crew, listOf("find me", "i need", "i want", "looking for", "are there any", "show me", "join a", "start a", "make a", "can i join a", "connect me with"), listOf("crew", "group", "squad", "people to go with", "friends to go with", "party buddies", "someone to go with", "other ravers", "a date", "company", "community"), listOf("", "for the party", "for tonight", "in pune", "for mumbai party")),
    Pattern(Intent.Crew, listOf("who is going", "who else is going", "is anyone going", "how many people are going", "anyone else coming", "i am going alone", "i am alone", "i am coming solo", "i dont know anyone", "my friends cancelled", "nobody to go with", "akela hu", "koi saath chalega", "kaun kaun ja raha hai"), listOf(""), listOf("", "to the party", "to this", "tonight", "to pune party", "help")),
    Pattern(Intent.Night, listOf("plan", "can you plan", "please plan", "organise", "sort out", "set up", "arrange", "help me plan", "make a plan for"), listOf("my night", "my whole night", "my saturday night", "my weekend", "new years eve", "everything for tonight", "my birthday night", "a full night out", "the entire evening"), listOf("", "for me", "in pune", "with outfit and crew", "please")),
    Pattern(Intent.Night, listOf("i want", "suggest", "give me", "find me"), listOf("a party and an outfit", "a party and clothes", "party outfit and crew", "parties and clothes", "a complete plan", "the full plan"), listOf("", "for tonight", "for the weekend")),
    Pattern(Intent.Details, listOf("what time does", "when does", "until when does", "how late does"), listOf("it", "the party", "this party", "pune party", "the event"), listOf("start", "end", "open", "close", "begin", "finish")),
    Pattern(Intent.Details, listOf("how much is", "how much for", "what is the price of", "what is the cost of", "price for", "cost of"), listOf("the ticket", "a ticket", "entry", "the pass", "a vip pass", "tickets", "two tickets", "the cover"), listOf("", "for the party", "at pune party", "per person")),
    Pattern(Intent.Details, listOf("who is", "which dj is", "which artist is", "tell me who is"), listOf("playing", "performing", "headlining", "the dj", "on the lineup", "spinning"), listOf("", "tonight", "at the party", "at mumbai party")),
    Pattern(Intent.Details, listOf("where is", "what is the address of", "location of", "how do i reach", "how do i get to", "tell me about", "more about", "more info on", "details of", "info on"), listOf("the party", "the venue", "it", "this party", "that one", "pune party", "the place"), listOf("", "please")),
    Pattern(Intent.Details, listOf("is there", "do they have", "will there be"), listOf("parking", "food", "a bar", "a smoking area", "a cloakroom", "a vip area", "an age limit", "free entry", "a camping area"), listOf("", "at the party", "there")),
    Pattern(Intent.Help, listOf("hi", "hey", "hello", "yo", "good evening", "good morning", "namaste"), listOf("", "there", "planner", "bunny", "rave bunny", "bro", "ai", "ravers", "how are you", "whats up"), listOf("")),
    Pattern(Intent.Help, listOf("what can you", "how can you", "what do you", "can you"), listOf("do", "help with", "help me", "help me with", "do for me"), listOf("", "exactly")),
    Pattern(Intent.Thanks, listOf("ok", "okay", "cool", "great", "nice", "thanks", "thank you", "perfect", "awesome", "super"), listOf("", "thanks", "thank you", "a lot", "so much", "bro", "got it", "that helps", "done", "bye"), listOf("")),
    Pattern(Intent.Drugs, listOf("where can i get", "where do i buy", "who sells", "can you get me", "i want some", "how much is", "is it ok to take", "can i bring"), listOf("mdma", "molly", "weed", "ganja", "drugs", "ecstasy", "acid", "lsd", "coke", "pills", "charas"), listOf("", "at the party", "in goa")),
    Pattern(Intent.Unwell, listOf("my friend", "someone", "a girl", "a guy", "he", "she"), listOf("collapsed", "fainted", "is not breathing", "is unconscious", "is very sick", "is hurt", "is bleeding", "passed out", "had too much to drink and wont wake up"), listOf("", "help", "at the party", "what do i do")),
    Pattern(Intent.Unwell, listOf("i feel", "i am feeling"), listOf("unsafe", "very sick", "dizzy", "scared", "like i will faint", "not well"), listOf("", "here", "right now", "help me")),
    Pattern(Intent.Unwell, listOf("someone", "a man", "this guy"), listOf("is following me", "is harassing me", "touched me", "spiked my drink", "wont leave me alone", "threatened me"), listOf("", "help", "at the party")),
    Pattern(Intent.Other, listOf("what is the weather", "will it rain", "how is the weather", "is it raining", "what is the temperature"), listOf(""), listOf("", "tonight", "in delhi", "at the party", "this weekend", "tomorrow", "like")),
    Pattern(Intent.Other, listOf("who won", "what is the score of", "when is"), listOf("the match", "the cricket match", "the ipl final", "the world cup", "the election"), listOf("", "today", "yesterday")),
    Pattern(Intent.Other, listOf("write", "fix", "solve", "translate", "explain", "read", "send"), listOf("my homework", "an essay", "a poem", "this code", "an email", "a message to my boss", "this sentence", "maths", "the news"), listOf("", "for me", "please")),
    Pattern(Intent.Other, listOf("book", "order", "call", "cancel", "track", "refund"), listOf("a cab", "a flight", "a hotel", "pizza", "dinner", "my order", "my ticket", "a train", "my payment"), listOf("", "for me", "now")),
    Pattern(Intent.Other, listOf("who is", "what is", "tell me about", "how old is"), listOf("the prime minister", "the president", "shah rukh khan", "bitcoin", "quantum physics", "the capital of india", "the stock market", "the meaning of life", "a black hole"), listOf("")),
)

/** [PLANNER_EXAMPLES] plus every combination in [PATTERNS], with a cap so no pattern drowns out the rest. */
internal fun plannerTraining(): Map<Intent, List<String>> {
    val out = Intent.entries.associateWith { (PLANNER_EXAMPLES[it].orEmpty() + PLANNER_EXAMPLES[it].orEmpty()).toMutableList() }
    for (p in PATTERNS) {
        val all = p.openers.flatMap { a -> p.middles.flatMap { b -> p.ends.map { c -> "$a $b $c".trim().replace("  ", " ") } } }
        val step = (all.size / 70).coerceAtLeast(1).let { if (it > 1 && it % 2 == 0) it + 1 else it }
        out.getValue(p.intent) += all.filterIndexed { i, _ -> i % step == 0 }
    }
    return out
}
