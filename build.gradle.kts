import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.KotlinJvm
import com.vanniktech.maven.publish.SourcesJar
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin)
    alias(libs.plugins.binary.compatibility.validator)
    `maven-publish`
    signing
    jacoco
    alias(libs.plugins.maven.publish)
}

// Maven Central coordinates. Older versions are on GitHub Packages as app.morphe:morphe-patcher.
group = "io.github.morpheapp"

tasks {
    processResources {
        // Gradle does not track what expand fills in, and would keep the resources of an older version
        inputs.property("projectVersion", project.version)
        expand("projectVersion" to project.version)
    }

    withType<Jar> {
        from(rootProject.file("LICENSE"))
        from(rootProject.file("NOTICE"))
    }

    test {
        useJUnitPlatform()
        testLogging {
            events("PASSED", "SKIPPED", "FAILED")
        }
        finalizedBy(jacocoTestReport)
        testLogging { exceptionFormat = TestExceptionFormat.FULL }
    }

    jacocoTestReport {
        dependsOn(test)
        reports {
            xml.required.set(true)
            html.required.set(true)
        }
    }
}

repositories {
    mavenLocal()
    mavenCentral()
    google()
    // Obtain baksmali/smali from source builds - https://github.com/iBotPeaches/smali
    // Remove when official smali releases come out again.
    maven {
        url = uri("https://jitpack.io")
        content {
            includeGroup("com.github.MorpheApp.smali")
            includeGroup("com.github.MorpheApp")
        }
    }
    maven {
        // A repository must be specified for some reason. "registry" is a dummy.
        url = uri("https://maven.pkg.github.com/MorpheApp/registry")
        credentials {
            username = project.findProperty("gpr.user") as String? ?: System.getenv("GITHUB_ACTOR")
            password = project.findProperty("gpr.key") as String? ?: System.getenv("GITHUB_TOKEN")
        }
    }
}

dependencies {
    compileOnly(libs.android) {
        // Exclude, otherwise the org.w3c.dom API breaks.
        exclude(group = "xerces", module = "xmlParserAPIs")
    }

    // Patches use the smali types of the public API, such as instructions and opcodes.
    api(libs.smali)

    implementation(libs.bcpkix.jdk18on)
    implementation(libs.apksig)
    implementation(libs.apkzlib)
    implementation(libs.arsclib)
    implementation(libs.guava)
    implementation(libs.kotlinx.coroutines.core)

    // Only the tests reach past the reflection the standard library has
    testImplementation(libs.kotlin.reflect)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit.jupiter.params)
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
        moduleName.set("morphe-patcher")
    }
}

tasks.withType<Test> {
    // Allow running the test suite against a specific JDK (e.g. -PtestJavaVersion=11)
    // while Gradle itself keeps running on JDK 17+. Used by CI to verify the library
    // works across the JDK versions it supports.
    providers.gradleProperty("testJavaVersion").orNull?.let { testJavaVersion ->
        javaLauncher.set(
            javaToolchains.launcherFor {
                languageVersion.set(JavaLanguageVersion.of(testJavaVersion.toInt()))
            },
        )
    }

    testLogging {
        // Uncomment to show println and exception stack traces in unit tests.
        // showStandardStreams = true
    }
}


java {
    targetCompatibility = JavaVersion.VERSION_11
}

// Publishes io.github.morpheapp:morphe-patcher to Maven Central. The credentials are read from the
// mavenCentralUsername and mavenCentralPassword Gradle properties (ORG_GRADLE_PROJECT_<name> in CI).
mavenPublishing {
    configure(KotlinJvm(javadocJar = JavadocJar.Empty(), sourcesJar = SourcesJar.Sources()))
    publishToMavenCentral(automaticRelease = true)
    signAllPublications()

    // Applies to all publications.
    pom {
        name = "Morphe Patcher"
        description = "Patcher used by Morphe."
        url = "https://morphe.software"

        licenses {
            license {
                name = "GNU General Public License v3.0"
                url = "https://www.gnu.org/licenses/gpl-3.0.en.html"
            }
        }
        developers {
            developer {
                id = "Morphe"
                name = "Morphe"
                email = "contact@morphe.software"
            }
        }
        scm {
            connection = "scm:git:git://github.com/MorpheApp/morphe-patcher.git"
            developerConnection = "scm:git:git@github.com:MorpheApp/morphe-patcher.git"
            url = "https://github.com/MorpheApp/morphe-patcher"
        }
    }
}

publishing {
    repositories {
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/MorpheApp/morphe-patcher")
            credentials {
                username = System.getenv("GITHUB_ACTOR")
                password = System.getenv("GITHUB_TOKEN")
            }
        }
    }

    publications {
        // Kept under the old group so existing projects keep resolving new versions from GitHub Packages.
        create<MavenPublication>("gitHubPackages") {
            from(components["java"])
            groupId = "app.morphe"
        }
    }
}

// Maven Central only gets the io.github.morpheapp publication, GitHub Packages only the app.morphe one.
tasks.withType<PublishToMavenRepository>().configureEach {
    onlyIf {
        (repository.name == "GitHubPackages") == (publication.groupId == "app.morphe")
    }
}

signing {
    useGpgCmd()
}

// Both publications share the same artifacts, so their signing tasks write the same signature files.
tasks.withType<AbstractPublishToMaven>().configureEach {
    dependsOn(tasks.withType<Sign>())
}
