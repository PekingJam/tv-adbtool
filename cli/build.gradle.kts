plugins {
    id("org.jetbrains.kotlin.jvm")
    id("application")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

application {
    mainClass.set("cn.dandaner.tvadb.cli.MainKt")
}

dependencies {
    implementation(project(":core"))
}

tasks.register<Jar>("fatJar") {
    archiveBaseName.set("tvadb-cli")
    archiveVersion.set("")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    manifest {
        attributes["Main-Class"] = "cn.dandaner.tvadb.cli.MainKt"
    }
    from(sourceSets.main.get().output)
    from({ configurations.runtimeClasspath.get().filter { it.name.endsWith(".jar") }.map { zipTree(it) } })
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/INDEX.LIST", "module-info.class", "META-INF/versions/*/module-info.class")
}
