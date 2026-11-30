plugins {
    kotlin("jvm")
    kotlin("plugin.serialization") version "1.9.22"
    id("com.google.protobuf")
    application
}

group = "com.glomidco.utlx"
// version: inherited from the root build (see `subprojects` there) — one source of truth

dependencies {
    // Internal dependencies
    implementation(project(":modules:core"))
    implementation(project(":modules:cli"))  // For TransformationService
    implementation(project(":modules:analysis"))
    implementation(project(":modules:bundle"))  // IF19: shared file-level Bundle Management layer (EF03 lockstep)

    // Format parsers/serializers
    implementation(project(":formats:xml"))
    implementation(project(":formats:json"))
    implementation(project(":formats:csv"))
    implementation(project(":formats:yaml"))
    implementation(project(":formats:xsd"))
    implementation(project(":formats:jsch"))
    implementation(project(":formats:avro"))
    implementation(project(":formats:protobuf"))
    implementation(project(":formats:odata"))
    implementation(project(":formats:osch"))
    implementation(project(":formats:tsch"))

    // Schema module
    implementation(project(":schema"))

    // Standard library
    implementation(project(":stdlib"))

    // Kotlin stdlib
    implementation(kotlin("stdlib"))
    implementation(kotlin("reflect"))

    // UUID v7 generation (RFC 9562) — Apache 2.0, by FasterXML/Jackson author
    implementation("com.fasterxml.uuid:java-uuid-generator:5.1.0")

    // Protobuf (for stdio-proto and grpc transport modes)
    implementation("com.google.protobuf:protobuf-java:3.25.3")
    implementation("com.google.protobuf:protobuf-kotlin:3.25.3")

    // gRPC (for grpc transport mode)
    implementation("io.grpc:grpc-protobuf:1.60.1")
    implementation("io.grpc:grpc-stub:1.60.1")
    implementation("io.grpc:grpc-netty-shaded:1.60.1")
    // Required for generated gRPC stubs at compile time
    compileOnly("org.apache.tomcat:annotations-api:6.0.53")

    // Schema validation (Phase D)
    implementation("com.networknt:json-schema-validator:1.5.1")

    // ASM for bytecode generation (COMPILED strategy)
    implementation("org.ow2.asm:asm:9.7")
    implementation("org.ow2.asm:asm-commons:9.7")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")

    // Jackson for YAML/JSON config and serialization
    implementation("com.fasterxml.jackson.core:jackson-core:2.16.1")
    implementation("com.fasterxml.jackson.core:jackson-databind:2.16.1")
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin:2.16.1")
    implementation("com.fasterxml.jackson.dataformat:jackson-dataformat-yaml:2.16.1")

    // Logging
    implementation("org.slf4j:slf4j-api:2.0.9")
    implementation("ch.qos.logback:logback-classic:1.4.14")

    // EF14: OpenTelemetry API (agent provides the SDK implementation at runtime)
    implementation("io.opentelemetry:opentelemetry-api:1.40.0")

    // Ktor for health endpoint
    implementation("io.ktor:ktor-server-core:2.3.7")
    implementation("io.ktor:ktor-server-netty:2.3.7")
    implementation("io.ktor:ktor-server-content-negotiation:2.3.7")
    implementation("io.ktor:ktor-serialization-jackson:2.3.7")
    implementation("io.ktor:ktor-server-cors:2.3.7")

    // Testing
    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.3")
    testImplementation("io.mockk:mockk:1.13.8")
    testImplementation("io.ktor:ktor-server-tests:2.3.7")
    testImplementation("io.ktor:ktor-server-test-host:2.3.7")
    testImplementation("io.grpc:grpc-testing:1.60.1")
}

application {
    mainClass.set("com.glomidco.utlx.engine.MainKt")

    // EB25: without this the plugin names everything after the Gradle project, so a distribution
    // would ship `bin/engine` with an `ENGINE_OPTS` override variable, while the jar is `utlxe`
    // (archiveBaseName below) and every document calls the binary `utlxe`.
    applicationName = "utlxe"

    // EB25: these must match deploy/docker/Dockerfile.engine's JAVA_OPTS, which is the authority
    // and what every shipped deployment actually runs. `-XX:+UseContainerSupport` was missing here,
    // so a distribution built through the `application` plugin would ignore cgroup memory limits
    // and size its heap from the host instead. Kept rather than deleted even though nothing builds
    // those scripts today: `stdio-proto` (Open-M) is how the .NET and Go wrappers drive the engine,
    // and such a consumer may want a plugin-generated distribution.
    //
    // `-Xmx3072m` is the default of UTLXE_HEAP_SIZE, which the Dockerfile reads at runtime; a Gradle
    // declaration cannot, so the value is restated and the generated script's $JAVA_OPTS handling
    // provides the override. The documented policy is in books/engine-azure, appendix B ("Why ZGC").
    applicationDefaultJvmArgs = listOf(
        "-Xmx3072m",
        "-XX:+UseZGC",
        "-XX:+ZGenerational",
        "-XX:+UseContainerSupport",
        "-XX:+AlwaysPreTouch"
    )
}

tasks.jar {
    manifest {
        attributes(
            "Main-Class" to "com.glomidco.utlx.engine.MainKt",
            "Implementation-Title" to "UTL-X Engine (UTLXE)",
            "Implementation-Version" to project.version
        )
    }

    archiveBaseName.set("utlxe")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(configurations.runtimeClasspath.get().map { if (it.isDirectory) it else zipTree(it) })
    dependsOn(configurations.runtimeClasspath)
}

tasks.test {
    useJUnitPlatform()
}

// Proto source: single source of truth at project root (proto/)
sourceSets {
    main {
        proto {
            srcDir("${rootProject.projectDir}/proto")
        }
    }
}

protobuf {
    protoc {
        artifact = "com.google.protobuf:protoc:3.25.3"
    }
    plugins {
        create("grpc") {
            artifact = "io.grpc:protoc-gen-grpc-java:1.60.1"
        }
    }
    generateProtoTasks {
        all().forEach { task ->
            task.plugins {
                create("grpc")
            }
        }
    }
}
