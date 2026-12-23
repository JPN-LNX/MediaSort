// Le moteur ne dépend pas d'Android : il se teste directement sur l'ordinateur.
plugins { id("org.jetbrains.kotlin.jvm") }

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11; freeCompilerArgs.add("-Xjdk-release=11") } }
java { sourceCompatibility = JavaVersion.VERSION_11; targetCompatibility = JavaVersion.VERSION_11 }

dependencies {
    compileOnly("org.json:json:20250517")       // fourni par Android
    testImplementation("org.json:json:20250517")
    testImplementation("junit:junit:4.13.2")
}
tasks.test { testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.SHORT } }
