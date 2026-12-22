// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

/** Small, explicit paradigms supplement frequency data. Never replace typed characters. */
internal object InflectedCompletion {
    private fun forms(subjects: String, vararg verbs: String): Map<String,List<String>> {
        val names = subjects.split(' ')
        val columns = verbs.map { it.split(' ').also { row -> require(row.size == names.size) } }
        return names.mapIndexed { index, name -> name to columns.map { it[index] } }.toMap()
    }
    private val paradigms = mapOf(
        "fr" to forms("je tu il elle nous vous ils elles",
            "suis es est est sommes êtes sont sont", "vais vas va va allons allez vont vont",
            "parle parles parle parle parlons parlez parlent parlent",
            "veux veux veut veut voulons voulez veulent veulent",
            "fais fais fait fait faisons faites font font", "peux peux peut peut pouvons pouvez peuvent peuvent",
            "travaille travailles travaille travaille travaillons travaillez travaillent travaillent",
            "prends prends prend prend prenons prenez prennent prennent",
            "viens viens vient vient venons venez viennent viennent",
            "dois dois doit doit devons devez doivent doivent",
            "sais sais sait sait savons savez savent savent",
            "connais connais connaît connaît connaissons connaissez connaissent connaissent",
            "lis lis lit lit lisons lisez lisent lisent",
            "écris écris écrit écrit écrivons écrivez écrivent écrivent",
            "comprends comprends comprend comprend comprenons comprenez comprennent comprennent",
            "finis finis finit finit finissons finissez finissent finissent"),
        "de" to forms("ich du er es wir ihr sie",
            "bin bist ist ist sind seid sind", "habe hast hat hat haben habt haben",
            "gehe gehst geht geht gehen geht gehen", "komme kommst kommt kommt kommen kommt kommen",
            "spreche sprichst spricht spricht sprechen sprecht sprechen",
            "kann kannst kann kann können könnt können", "möchte möchtest möchte möchte möchten möchtet möchten",
            "fahre fährst fährt fährt fahren fahrt fahren",
            "lese liest liest liest lesen lest lesen",
            "nehme nimmst nimmt nimmt nehmen nehmt nehmen",
            "sehe siehst sieht sieht sehen seht sehen",
            "muss musst muss muss müssen müsst müssen",
            "helfe hilfst hilft hilft helfen helft helfen",
            "esse isst isst isst essen esst essen",
            "gebe gibst gibt gibt geben gebt geben",
            "werde wirst wird wird werden werdet werden",
            "will willst will will wollen wollt wollen"),
        "ru" to forms("я ты он она мы вы они",
            "хочу хочешь хочет хочет хотим хотите хотят", "иду идёшь идёт идёт идём идёте идут",
            "знаю знаешь знает знает знаем знаете знают", "говорю говоришь говорит говорит говорим говорите говорят",
            "могу можешь может может можем можете могут", "работаю работаешь работает работает работаем работаете работают",
            "люблю любишь любит любит любим любите любят",
            "пишу пишешь пишет пишет пишем пишете пишут",
            "читаю читаешь читает читает читаем читаете читают",
            "живу живёшь живёт живёт живём живёте живут",
            "буду будешь будет будет будем будете будут",
            "понимаю понимаешь понимает понимает понимаем понимаете понимают",
            "смотрю смотришь смотрит смотрит смотрим смотрите смотрят",
            "учу учишь учит учит учим учите учат",
            "думаю думаешь думает думает думаем думаете думают",
            "еду едешь едет едет едем едете едут",
            "учусь учишься учится учится учимся учитесь учатся",
            "делаю делаешь делает делает делаем делаете делают"))
    private val pairs = mapOf(
        "fr" to mapOf("bonne" to listOf("journée","soirée","nuit"),"merci" to listOf("beaucoup"),"à" to listOf("demain","bientôt"),
            "avons" to listOf("fait","pris","vu","reçu","fini","compris"),
            "avez" to listOf("fait","pris","vu","reçu","fini","compris"),
            "très" to listOf("bien","bon","belle","important")),
        "de" to mapOf("guten" to listOf("morgen","tag","abend"),"vielen" to listOf("dank"),"bis" to listOf("morgen","später"),
            "habe" to listOf("gemacht","gesehen","gelesen","geschrieben","verstanden"),
            "haben" to listOf("gemacht","gesehen","gelesen","geschrieben","verstanden"),
            "bin" to listOf("gegangen","gefahren","gekommen","gewesen")),
        "ru" to mapOf("доброе" to listOf("утро"),"добрый" to listOf("день","вечер"),"большое" to listOf("спасибо"),"до" to listOf("свидания","завтра"),
            "очень" to listOf("хорошо","рад","рада","важно")))
    private val bridges = mapOf(
        "fr" to setOf("ne","vous","nous","lui","leur","y","en"),
        "de" to setOf("auch","jetzt","heute","oft","noch"),
        "ru" to setOf("не","уже","тоже","часто","сейчас"))
    private val frenchFuture = setOf("vais","vas","va","allons","allez","vont")
    private val germanModals = setOf("kann","kannst","können","könnt","muss","musst","müssen","müsst","möchte","möchtest","möchten","möchtet")
    private val germanInfinitives = listOf("arbeiten","kommen","helfen","gehen","lesen","sprechen","fahren","lernen")
    private val russianFuture = setOf("буду","будешь","будет","будем","будете","будут")
    private val russianInfinitives = listOf("работать","читать","писать","делать","говорить","учиться","смотреть")
    private val frenchAux = setOf("ai","as","a","avons","avez","ont")
    private val germanAux = setOf("habe","hast","hat","haben","habt")
    private val germanMotion = setOf("bin","bist","ist","sind","seid")
    private val nearFuture = listOf("faire","voir","partir","prendre","travailler")
    private val constructions = mapOf(
        "fr" to mapOf("je voudrais" to listOf("savoir","réserver","acheter","prendre"),
            "nous sommes" to listOf("arrivés","partis","allés")),
        "de" to mapOf("mit dem" to listOf("zug","auto","bus","fahrrad"),
            "mit der" to listOf("bahn","familie","freundin","straßenbahn"),
            "in der" to listOf("stadt","schule","nähe","woche"),
            "zum beispiel" to listOf("auch","wenn"),
            "ich möchte" to listOf("wissen","bestellen","fragen","kaufen")),
        "ru" to mapOf("я хочу" to listOf("сказать","узнать","купить","спросить"),
            "из нового" to listOf("дома","города","офиса"),
            "из новой" to listOf("школы","квартиры","компании"),
            "к новой" to listOf("школе","квартире","компании"),
            "с новой" to listOf("школой","квартирой","компанией"),
            "в новом" to listOf("доме","городе","году","офисе"),
            "в новую" to listOf("школу","квартиру","компанию"),
            "в новой" to listOf("школе","квартире","компании"),
            "я живу" to listOf("здесь","один","одна"),
            "мы будем" to listOf("вместе","работать","ждать","готовы")))

    fun rank(language: String, previous: String, raw: String, frequency: List<String>): List<String> =
        rank(language, previous, raw, frequency, "")

    fun rank(language: String, previous: String, raw: String, frequency: List<String>,
             preceding: String): List<String> {
        val prefix = raw.lowercase()
        if (prefix.isEmpty()) return emptyList()
        val word = previous.lowercase()
        val prior = preceding.lowercase()
        val anchor = if (word in bridges[language].orEmpty() &&
            (prior in paradigms[language].orEmpty() || (language == "fr" && prior == "on"))) preceding else previous
        val subject = if (language == "fr" && anchor.lowercase() == "on") "il" else anchor.lowercase()
        val phrase = constructions[language]?.get("$prior $word").orEmpty()
        val complement = when {
            language == "fr" && word in frenchFuture -> nearFuture
            language == "fr" && word in frenchAux -> pairs.getValue("fr").getValue("avons")
            language == "de" && word in germanAux -> pairs.getValue("de").getValue("haben")
            language == "de" && word in germanMotion -> pairs.getValue("de").getValue("bin")
            language == "de" && word in germanModals -> germanInfinitives
            language == "ru" && word in russianFuture -> russianInfinitives
            else -> emptyList()
        }
        val verbs = paradigms[language]?.get(subject).orEmpty()
        val contextual = if (language == "de" && anchor == "sie")
            paradigms.getValue("de").getValue("er") + verbs
        else verbs + pairs[language]?.get(word).orEmpty()
        return (phrase + complement + contextual + frequency).asSequence().filter { it.length > prefix.length && it.startsWith(prefix) }
            .distinct().take(6).toList()
    }
}
