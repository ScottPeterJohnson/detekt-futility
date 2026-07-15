plugins {
    kotlin("jvm") version "2.4.10"
    id("com.vanniktech.maven.publish") version "0.34.0"
}

group = "net.justmachinery.futility"
version = "1.0.0"

dependencies {
    compileOnly("dev.detekt:detekt-api:2.0.0-alpha.5")

    // detekt-test declares a dependency on detekt-api's test fixtures, but the alpha.4/alpha.5
    // publications are missing the test-fixtures jar variant, so resolution fails
    // (https://github.com/detekt/detekt/issues/9409, fixed after alpha.5 by PR #9439 —
    // this workaround can be dropped once we upgrade past alpha.5). We don't use the affected
    // helpers (FileProcessListener test extensions); exclude detekt-api from detekt-test and
    // depend on it directly instead.
    testImplementation("dev.detekt:detekt-test:2.0.0-alpha.5") {
        exclude(group = "dev.detekt", module = "detekt-api")
    }
    testImplementation("dev.detekt:detekt-api:2.0.0-alpha.5")
    testImplementation("dev.detekt:detekt-test-junit:2.0.0-alpha.5")
    testImplementation("io.kotest:kotest-assertions-core:5.9.1")
    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    systemProperty("junit.jupiter.testinstance.lifecycle.default", "per_class")
    systemProperty("compile-test-snippets", project.hasProperty("compile-test-snippets"))
}

mavenPublishing {
    publishToMavenCentral()
    signAllPublications()

    coordinates(groupId = "net.justmachinery.futility", artifactId = "detekt-futility", version = version.toString())
    pom {
        name.set("detekt-futility")
        description.set("Custom detekt rules requiring type resolution: UnrelatedTypeEquality and ToStringNotAllowed.")
        url.set("https://github.com/ScottPeterJohnson/detekt-futility")
        licenses {
            license {
                name.set("The Apache License, Version 2.0")
                url.set("http://www.apache.org/licenses/LICENSE-2.0.txt")
            }
        }
        developers {
            developer {
                name.set("Scott Johnson")
                email.set("mavenfutility@justmachinery.net")
            }
        }
        scm {
            connection.set("scm:git:git://github.com/ScottPeterJohnson/detekt-futility.git")
            developerConnection.set("scm:git:ssh://github.com/ScottPeterJohnson/detekt-futility.git")
            url.set("https://github.com/ScottPeterJohnson/detekt-futility")
        }
    }
}
