import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm") version "2.5.0"
}

val pluginVersion = providers.gradleProperty("pluginVersion").get()
val josmVersion = providers.gradleProperty("josmVersion").get()
version = pluginVersion

repositories {
    mavenCentral()
    maven("https://josm.openstreetmap.de/repository/releases/")
}

dependencies {
    // JOSM is already there when the plugin runs: it is only needed to compile and test.
    compileOnly("org.openstreetmap.josm:josm:$josmVersion")
    testImplementation("org.openstreetmap.josm:josm:$josmVersion")
    testImplementation(kotlin("test"))
}

// JOSM 19700 runs on Java 17 and later.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

/**
 * Turns po/<language>.po into the data/<language>.lang files that JOSM reads from plugins. The format is
 * described in JOSM's I18n.load: en.lang and every translation list the same strings in the same order.
 */
val compileTranslations = tasks.register("compileTranslations") {
    val sources = layout.projectDirectory.dir("po")
    val target = layout.buildDirectory.dir("translations")
    inputs.dir(sources)
    outputs.dir(target)
    doLast {
        val entry = Regex("""^msgid "(.+)"\r?\nmsgstr "(.*)"""", RegexOption.MULTILINE)
        fun unescape(text: String) = text.replace("\\\"", "\"").replace("\\n", "\n").replace("\\\\", "\\")
        val languages = sources.asFile.listFiles { file -> file.extension == "po" }!!.associateTo(sortedMapOf()) { file ->
            file.nameWithoutExtension to entry.findAll(file.readText())
                .associate { unescape(it.groupValues[1]) to unescape(it.groupValues[2]) }
        }
        // Until someone translates it, European Portuguese uses the Brazilian translation.
        languages["pt_BR"]?.let { languages.putIfAbsent("pt", it) }
        val texts = languages.values.flatMap { it.keys }.distinct()
        fun write(language: String, strings: List<String>) {
            val bytes = ByteArrayOutputStream()
            DataOutputStream(bytes).use { out ->
                for (string in strings) {
                    val data = string.toByteArray()
                    out.writeShort(data.size) // zero means not translated
                    out.write(data)
                }
                out.writeShort(0xFFFF) // end of the singular strings; there are no plurals
            }
            target.get().file("data/$language.lang").asFile.apply { parentFile.mkdirs() }.writeBytes(bytes.toByteArray())
        }
        target.get().asFile.deleteRecursively()
        write("en", texts)
        languages.forEach { (language, strings) -> write(language, texts.map { strings[it].orEmpty() }) }
    }
}

sourceSets.main { resources.srcDir(compileTranslations) }

tasks.test {
    useJUnitPlatform()
    inputs.dir("po")
}

tasks.jar {
    // JOSM identifies the plugin by its file name, so the version is left out of it.
    archiveFileName.set("idesque.jar")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    // JOSM does not provide the Kotlin standard library, so it goes inside the jar.
    from({ configurations.runtimeClasspath.get().map { zipTree(it) } }) {
        exclude("META-INF/MANIFEST.MF", "META-INF/versions/**", "**/module-info.class")
    }
    from(listOf("LICENSE", "THIRD-PARTY-NOTICES.md")) { into("META-INF") }
    val portuguese = "[Em testes] Deixa o mapa com a cara do editor iD: estilo embutido, pontos, cursores e seleção."
    manifest {
        attributes(
            "Plugin-Class" to "org.openstreetmap.josm.plugins.idesque.IdesquePlugin",
            "Plugin-Version" to pluginVersion,
            "Plugin-Mainversion" to josmVersion,
            "Plugin-Minimum-Java-Version" to "17",
            "Plugin-Description" to
                "[Testing] Makes the map look and feel like the iD editor: bundled map style, points, cursors and selection.",
            "pt_BR_Plugin-Description" to portuguese,
            "pt_Plugin-Description" to portuguese,
            "Plugin-Canloadatruntime" to "true",
            // Loads before the styles are read, so that JOSM finds the bundled style at startup.
            "Plugin-Early" to "true",
            "Author" to "Gustavo Soares",
        )
    }
}
