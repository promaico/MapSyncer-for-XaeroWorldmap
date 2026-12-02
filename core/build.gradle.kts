plugins {
    `java-library`
}

evaluationDependsOn(":lz4-relocated")

// relocated lz4 (com.mapsyncer.net.jpountz); the mod jar bundles its classes
val lz4Jar = project(":lz4-relocated").tasks.named<Jar>("shadowJar")

dependencies {
    api(files(lz4Jar.flatMap { it.archiveFile }).builtBy(lz4Jar))
    compileOnly(libs.slf4j.api)
    compileOnly(libs.gson)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation(libs.gson)
    testImplementation(libs.slf4j.api)
}

tasks.test {
    useJUnitPlatform()
}
