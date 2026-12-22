import java.util.zip.ZipFile

plugins { java }

java { toolchain.languageVersion.set(JavaLanguageVersion.of(25)) }
repositories { mavenCentral() }

// The upstream sources remain available for porting, outside the runtime classpath.
sourceSets {
    main {
        java.setSrcDirs(listOf("src/artefact/java"))
        resources.setSrcDirs(listOf("src/artefact/resources"))
    }
    test {
        java.setSrcDirs(listOf("src/artefactTest/java"))
        resources.setSrcDirs(listOf("src/artefactTest/resources"))
    }
}

val leafHome = providers.gradleProperty("leafHome").orElse(providers.environmentVariable("LEAF_HOME"))
val leafLibraries = files(provider {
    val dir = rootProject.file(leafHome.orNull ?: error("Set -PleafHome=<Leaf 26.2 server directory> or LEAF_HOME"))
    val jars = fileTree(dir.resolve("libraries")) {
        include("**/leaf-api-26.2.build.105-alpha.jar", "**/brigadier-1.3.10.jar",
                "**/adventure-*-5.2.0.jar", "**/examination-*-1.3.0.jar", "**/bungeecord-chat-*.jar",
                "**/annotations-26.0.2-1.jar", "**/guava-33.6.0-jre.jar", "**/failureaccess-1.0.3.jar",
                "**/jspecify-1.0.0.jar", "**/snakeyaml-2.6.jar", "**/gson-2.14.0.jar",
                "**/slf4j-api-2.0.18.jar", "**/sqlite-jdbc-3.49.1.0.jar", "**/fastutil-8.5.19.jar")
    }.files
    require(jars.count { it.name.startsWith("leaf-api-") } == 1) { "Expected Leaf 26.2 build 105 libraries" }
    jars
})
dependencies {
    compileOnly(leafLibraries)
    testImplementation(leafLibraries)
    testImplementation("org.junit.jupiter:junit-jupiter:5.13.2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.13.2")
}
tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.add("-Xlint:deprecation")
}
tasks.processResources {
    val release = project.version.toString()
    inputs.property("version", release)
    filesMatching("paper-plugin.yml") { expand("version" to release) }
}
tasks.test {
    useJUnitPlatform()
    testLogging { events("passed", "skipped", "failed") }
}
tasks.jar {
    archiveBaseName.set(rootProject.name)
    from(rootProject.file("License.md")) { into("META-INF") }
    manifest.attributes("paperweight-mappings-namespace" to "mojang")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

val pluginJar = tasks.jar.flatMap { it.archiveFile }
val verifyPlugin = tasks.register("verifyPlugin") {
    group = "verification"
    inputs.file(pluginJar)
    doLast {
        ZipFile(pluginJar.get().asFile).use { zip ->
            val names = zip.entries().asSequence().filterNot { it.isDirectory }.map { it.name }.toList()
            require(names.distinct().size == names.size) { "Duplicate JAR entry" }
            val resources = setOf("META-INF/MANIFEST.MF", "META-INF/License.md", "config.yml", "books.yml", "workshop.yml",
                "equipment.yml", "enchantments.yml", "items.yml", "messages.yml", "menus.yml", "paper-plugin.yml")
            require(names.containsAll(resources)) { "Missing plugin resource" }
            require(names.all { it in resources || (it.startsWith("cn/artefact/enchanted/") && it.endsWith(".class")) }) {
                "Unexpected material in AE plugin"
            }
            val descriptor = zip.getInputStream(zip.getEntry("paper-plugin.yml")).bufferedReader().use { it.readText() }
            require("name: ArtefactEnchanted" in descriptor && "EnchantmentSlots" !in descriptor)
            require("cn/artefact/enchanted/ArtefactEnchanted.class" in names)
        }
    }
}
tasks.check { dependsOn(verifyPlugin) }
