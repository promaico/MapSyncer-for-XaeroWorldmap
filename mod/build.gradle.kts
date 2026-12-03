plugins {
    alias(libs.plugins.fabric.loom)
}

evaluationDependsOn(":core")

// Client-only code (Xaero bridge, client session wiring) lives in src/client and never loads on a dedicated server.
loom {
    splitEnvironmentSourceSets()
    mods {
        register("spawnmap") {
            sourceSet(sourceSets.main.get())
            sourceSet(sourceSets.getByName("client"))
        }
    }
}

dependencies {
    minecraft(libs.minecraft)
    implementation(libs.fabric.loader)
    implementation(libs.fabric.api)
    implementation(libs.fabric.permissions.api)
    include(libs.fabric.permissions.api)

    implementation(project(":core"))
}

tasks.processResources {
    val modVersion = project.version.toString()
    inputs.property("version", modVersion)
    filesMatching("fabric.mod.json") {
        expand("version" to modVersion)
    }
}

// Single-file distribution: core classes and the relocated lz4 go straight into the mod jar.
tasks.jar {
    dependsOn(":lz4-relocated:shadowJar")
    from(project(":core").extensions.getByType<SourceSetContainer>()["main"].output)
    from({ zipTree(project(":lz4-relocated").tasks.named<Jar>("shadowJar").get().archiveFile) }) {
        exclude("META-INF/MANIFEST.MF")
    }
    from(rootProject.file("LICENSE")) { rename { "${it}_spawnmap" } }
    from(rootProject.file("NOTICE.md"))
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

base {
    archivesName = "spawnmap"
}
