// AGP 8.13 bundles an R8 that cannot read Kotlin 2.4 metadata, and the release build warns
// "An error occurred when parsing kotlin metadata". This newer R8 reads it. Remove this block
// after the move to an AGP version whose own R8 supports the project's Kotlin version.
buildscript {
    repositories { google() }
    dependencies { classpath("com.android.tools:r8:9.5.39") }
}
