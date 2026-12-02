package dev.r9

/** The test fixtures, all real, as served on 2 December 2026: phoronix.rss and 4pda.rss (4PDA's
 *  in windows-1251), github-releases.atom; phoronix-article.html, a Phoronix article page,
 *  shortened; 4pda-article.html, a 4PDA article page as the phone got it (windows-1251), with its
 *  scripts, styles and icons taken out. */
object Fixtures {
    fun bytes(name: String): ByteArray =
        Fixtures::class.java.getResourceAsStream("/fixtures/$name")!!.use { it.readBytes() }

    fun text(name: String): String = String(bytes(name), Charsets.UTF_8)
}
