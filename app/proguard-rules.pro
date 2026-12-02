# Shrink and optimize, but don't obfuscate, so stack traces in bug reports stay readable.
-dontobfuscate
# jsoup refers to re2j, an optional regex engine it only loads when present.
-dontwarn com.google.re2j.**
