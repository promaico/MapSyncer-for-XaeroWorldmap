plugins {
    `java-library`
    alias(libs.plugins.shadow)
}

val lz4Shadow: Configuration by configurations.creating {
    isCanBeResolved = true
    isCanBeConsumed = false
}

dependencies {
    lz4Shadow(libs.lz4)
}

tasks.jar {
    enabled = false
}

tasks.shadowJar {
    archiveClassifier = ""
    archiveBaseName = "lz4-relocated"
    configurations = listOf(lz4Shadow)
    // relocate net.jpountz away from other mods' copies (upstream issue #13)
    relocate("net.jpountz", "com.mapsyncer.net.jpountz")
    exclude("net/jpountz/util/linux/**", "net/jpountz/util/darwin/**", "net/jpountz/util/win32/**")
    exclude("org/slf4j/**")
    exclude("META-INF/versions/9/module-info.class")
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

tasks.build {
    dependsOn(tasks.shadowJar)
}
