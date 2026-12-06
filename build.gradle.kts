plugins {
  alias(libs.plugins.kotlin.jvm)
  `maven-publish`
}

group = "io.pele"
version = "1.13.0"

java {
  sourceCompatibility = JavaVersion.VERSION_11
  targetCompatibility = JavaVersion.VERSION_11
  withSourcesJar()
  withJavadocJar()
}

kotlin {
  compilerOptions {
    jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
  }
}

dependencies {
  testImplementation(libs.junit)
}

publishing {
  publications {
    create<MavenPublication>("maven") {
      from(components["java"])
      artifactId = "pele"
      pom {
        name.set("Pele Kotlin")
        description.set("Fast, pure-Kotlin Mermaid diagram parser and SVG renderer with zero runtime dependencies.")
        url.set("https://github.com/Reaziii/pele_kotlin")
        licenses {
          license {
            name.set("MIT License")
            url.set("https://opensource.org/licenses/MIT")
          }
        }
        developers {
          developer {
            id.set("Reaziii")
            name.set("Reaz Ahammed")
            url.set("https://github.com/Reaziii")
          }
        }
        scm {
          connection.set("scm:git:git://github.com/Reaziii/pele_kotlin.git")
          developerConnection.set("scm:git:ssh://git@github.com:Reaziii/pele_kotlin.git")
          url.set("https://github.com/Reaziii/pele_kotlin")
        }
      }
    }
  }
}
