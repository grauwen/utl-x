plugins {
    kotlin("jvm") version "1.9.21"
    `java-library`
    `maven-publish`
    // B75: the `antlr` plugin was removed. It generated nothing -- UDMLang.g4 lives under
    // src/main/antlr4 (the Maven layout) while the plugin reads src/main/antlr, so
    // generateGrammarSource was permanently NO-SOURCE -- and nothing in the codebase imports
    // org.antlr. Its only real effect was to put the ANTLR *generator* on every runtime
    // classpath, which shipped 14.70 MB of unreachable code (ICU4J, the tool, ST4, treelayout)
    // in cli, utlxe and utlxd alike. The grammar is kept as a specification; see the note at
    // the top of UDMLang.g4.
}

group = "com.glomidco.utlx"
// version: inherited from the root build (see `subprojects` there) — one source of truth

// Repository management is handled in settings.gradle.kts

dependencies {
    // Kotlin standard library
    implementation(kotlin("stdlib"))
    implementation(kotlin("reflect"))

    // Logging
    implementation("org.slf4j:slf4j-api:2.0.9")
    implementation("io.github.microutils:kotlin-logging-jvm:3.0.5")
    implementation("ch.qos.logback:logback-classic:1.4.11")  // implementation (not runtime) for DebugConfig

    // Testing
    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.1")
    testImplementation("io.kotest:kotest-assertions-core:5.8.0")
    testImplementation("io.mockk:mockk:1.13.8")
}

tasks.test {
    useJUnitPlatform()
}

kotlin {
    jvmToolchain(17)
}

java {
    withSourcesJar()
    withJavadocJar()
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
            
            pom {
                name.set("UTL-X Core")
                description.set("Core language implementation for UTL-X transformation language")
                url.set("https://github.com/grauwen/utl-x")
                
                licenses {
                    license {
                        name.set("AGPL-3.0")
                        url.set("https://www.gnu.org/licenses/agpl-3.0.txt")
                    }
                }
                
                developers {
                    developer {
                        id.set("grauwen")
                        name.set("Ir. Marcel A. Grauwen")
                    }
                }
                
                scm {
                    connection.set("scm:git:git://github.com/grauwen/utl-x.git")
                    developerConnection.set("scm:git:ssh://github.com/grauwen/utl-x.git")
                    url.set("https://github.com/grauwen/utl-x")
                }
            }
        }
    }
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile> {
    kotlinOptions {
        freeCompilerArgs += "-Xjsr305=strict"
        jvmTarget = "17"
    }
}
