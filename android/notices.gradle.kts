// Both Android hosts package the same notices from the reviewed license tree.
val syncCrateNotices by tasks.registering(Sync::class) {
    val crate = project.extra["crateSourceDir"] as File
    from(crate.resolve("licenses/android"))
    from(crate.resolve("NOTICE")) { rename { "Crate-NOTICE.txt" } }
    into(layout.buildDirectory.dir("generated/crate-notices/notices"))
    duplicatesStrategy = DuplicatesStrategy.FAIL
    doFirst {
        for (name in listOf("licenses/android/INDEX.md", "licenses/android/Apache-2.0.txt", "NOTICE")) {
            check(crate.resolve(name).isFile) { "Missing Crate notice: $name" }
        }
    }
}
tasks.named("preBuild") { dependsOn(syncCrateNotices) }
