package dev.r9.feed

/** The channels R9 comes with: the two the suite's owner reads (Phoronix, 4PDA), on from the
 *  start, and the five main news sites of five countries, off until switched on. Every URL was
 *  checked to serve a live feed from the phone (December 2026); a site that moves its feed only needs this list
 *  changed, since a channel is kept by its [Channel.id], not its URL. */
object Catalog {

    const val TECH = "Tech"

    val groups = listOf(TECH, "Russia", "USA", "UK", "Germany", "France")

    val channels: List<Channel> = listOf(
        Channel("phoronix", "Phoronix", "https://www.phoronix.com/rss.php", TECH, enabled = true, builtIn = true),
        Channel("4pda", "4PDA", "https://4pda.to/feed/", TECH, enabled = true, builtIn = true),

        Channel("ru-ria", "РИА Новости", "https://ria.ru/export/rss2/archive/index.xml", "Russia"),
        Channel("ru-tass", "ТАСС", "https://tass.ru/rss/v2.xml", "Russia"),
        Channel("ru-interfax", "Интерфакс", "https://www.interfax.ru/rss.asp", "Russia"),
        Channel("ru-kommersant", "Коммерсантъ", "https://www.kommersant.ru/RSS/news.xml", "Russia"),
        Channel("ru-lenta", "Lenta.ru", "https://lenta.ru/rss/news", "Russia"),

        Channel("us-nyt", "The New York Times", "https://rss.nytimes.com/services/xml/rss/nyt/HomePage.xml", "USA"),
        Channel("us-npr", "NPR News", "https://feeds.npr.org/1001/rss.xml", "USA"),
        Channel("us-wapo", "The Washington Post", "https://feeds.washingtonpost.com/rss/national", "USA"),
        Channel("us-abc", "ABC News", "https://abcnews.go.com/abcnews/topstories", "USA"),
        Channel("us-cbs", "CBS News", "https://www.cbsnews.com/latest/rss/main", "USA"),

        Channel("uk-bbc", "BBC News", "https://feeds.bbci.co.uk/news/rss.xml", "UK"),
        Channel("uk-sky", "Sky News", "https://feeds.skynews.com/feeds/rss/home.xml", "UK"),
        Channel("uk-independent", "The Independent", "https://www.independent.co.uk/news/uk/rss", "UK"),
        Channel("uk-standard", "Evening Standard", "https://www.standard.co.uk/rss", "UK"),
        Channel("uk-dailymail", "Daily Mail", "https://www.dailymail.co.uk/news/index.rss", "UK"),

        Channel("de-tagesschau", "tagesschau", "https://www.tagesschau.de/xml/rss2", "Germany"),
        Channel("de-spiegel", "DER SPIEGEL", "https://www.spiegel.de/schlagzeilen/index.rss", "Germany"),
        Channel("de-zeit", "ZEIT ONLINE", "https://newsfeed.zeit.de/index", "Germany"),
        Channel("de-faz", "FAZ", "https://www.faz.net/rss/aktuell/", "Germany"),
        Channel("de-sz", "Süddeutsche Zeitung", "https://rss.sueddeutsche.de/rss/Topthemen", "Germany"),

        Channel("fr-lemonde", "Le Monde", "https://www.lemonde.fr/rss/une.xml", "France"),
        Channel("fr-figaro", "Le Figaro", "https://www.lefigaro.fr/rss/figaro_actualites.xml", "France"),
        Channel("fr-france24", "France 24", "https://www.france24.com/fr/rss", "France"),
        Channel("fr-liberation", "Libération", "https://www.liberation.fr/arc/outboundfeeds/rss-all/?outputType=xml", "France"),
        Channel("fr-franceinfo", "franceinfo", "https://www.francetvinfo.fr/titres.rss", "France"),
    ).map { it.copy(builtIn = true) }

    fun byId(id: String): Channel? = channels.firstOrNull { it.id == id }
}
