package dev.r9

/** The test fixtures: phoronix.rss and 4pda.rss are the real feeds as served on 2 December 2026
 *  (4PDA's in windows-1251, as it serves it), github-releases.atom a real Atom feed;
 *  phoronix-article.html is a real Phoronix article page, shortened; 4pda-article.html is a page
 *  written in 4PDA's article markup (its pages ask automated clients for a browser check, so a
 *  real one couldn't be saved), stored in windows-1251 as 4PDA serves them. */
object Fixtures {
    fun bytes(name: String): ByteArray =
        Fixtures::class.java.getResourceAsStream("/fixtures/$name")!!.use { it.readBytes() }

    fun text(name: String): String = String(bytes(name), Charsets.UTF_8)
}
