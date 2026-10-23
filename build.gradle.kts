@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

plugins {
    id("idea")
    // Declared once here (apply false) so every module shares a single plugin classloader.
    // Convention plugins in build-logic compile against these plugins with compileOnly.
    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.androidMultiplatformLibrary) apply false
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.composeCompiler) apply false
    alias(libs.plugins.kotlinJvm) apply false
    alias(libs.plugins.kotlinMultiplatform) apply false
    alias(libs.plugins.kotlinSerialization) apply false
    alias(libs.plugins.buildkonfig) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.androidxRoom3) apply false
}

idea {
    module {
        excludeDirs.add(layout.projectDirectory.dir("supabase/.temp").asFile)
        excludeDirs.add(layout.projectDirectory.dir(".kotlin").asFile)
    }
}

// Clean up leftover crash/build logs during Gradle Sync and synchronize the IDE project dictionary
// (including any local Xcode SPM `Package.resolved` and `supabase/.temp` words) so
// `SpellCheckingInspection` sees all project terms immediately.
run {
    layout.projectDirectory.file("build-full.log").asFile.delete()
    layout.projectDirectory.file("warnings.log").asFile.delete()
    layout.projectDirectory.dir(".kotlin/errors").asFile.deleteRecursively()

    // Kotlin 2.4's classpath-snapshot incremental compiler (`ClasspathChangesComputer`) throws an
    // unrecoverable `IllegalStateException` when `.git/HEAD` switches across branches whose upstream
    // interfaces gained or changed nested members. Purge `*/build/kotlin` once per branch switch
    // while keeping full incremental compilation within every branch.
    val gitHeadFile = layout.projectDirectory.file(".git/HEAD").asFile
    val currentHead = if (gitHeadFile.isFile) gitHeadFile.readText().trim() else ""
    val icStampFile = layout.projectDirectory.file("build/kotlin-ic-head.txt").asFile
    val recordedHead = if (icStampFile.isFile) icStampFile.readText().trim() else null
    if (recordedHead != currentHead) {
        val includeRegex = Regex("""include\(":([^"]+)"\)""")
        val settingsFile = layout.projectDirectory.file("settings.gradle.kts").asFile
        if (settingsFile.isFile) {
            includeRegex.findAll(settingsFile.readText()).forEach { match ->
                val relDir = match.groupValues[1].replace(':', '/')
                layout.projectDirectory.dir("$relDir/build/kotlin").asFile.deleteRecursively()
                layout.projectDirectory.dir("$relDir/build/classes/kotlin").asFile.deleteRecursively()
                layout.projectDirectory.dir("$relDir/build/tmp/kotlin-classes").asFile.deleteRecursively()
            }
        }
        layout.projectDirectory.dir("build/kotlin").asFile.deleteRecursively()
        icStampFile.parentFile.mkdirs()
        icStampFile.writeText("$currentHead\n")
    }

    val dictionariesDir = layout.projectDirectory.dir(".idea/dictionaries").asFile
    val dicFile = dictionariesDir.resolve("metochat.dic")
    if (dicFile.exists()) {
        val wordRegex = Regex("[A-Za-z]{3,40}")
        val subWordRegex = Regex("[A-Z]+(?=[A-Z][a-z])|[A-Z]?[a-z]+|[A-Z]+")
        val words = dicFile.readLines().filter { it.isNotBlank() }.toSortedSet()

        listOf(
            layout.projectDirectory.dir("iosApp").asFile,
            layout.projectDirectory.dir("supabase/.temp").asFile,
        ).forEach { scanDir ->
            if (scanDir.exists()) {
                scanDir.walkTopDown()
                    .filter { it.isFile && it.extension != "png" }
                    .forEach { file ->
                        val content = runCatching { file.readText() }.getOrDefault("")
                        wordRegex.findAll(content).forEach { match ->
                            words.add(match.value.lowercase())
                            subWordRegex.findAll(match.value).forEach { sub ->
                                if (sub.value.length in 3..40) {
                                    words.add(sub.value.lowercase())
                                }
                            }
                        }
                    }
            }
        }

        val dicContent = words.joinToString("\n", postfix = "\n")
        if (dicFile.readText() != dicContent) {
            dicFile.writeText(dicContent)
        }

        fun dictionaryXml(dictName: String): String = buildString {
            appendLine("<component name=\"ProjectDictionaryState\">")
            appendLine("  <dictionary name=\"$dictName\">")
            appendLine("    <words>")
            for (word in words) {
                val escaped = word
                    .replace("&", "&amp;")
                    .replace("<", "&lt;")
                    .replace(">", "&gt;")
                    .replace("'", "&apos;")
                appendLine("      <w>$escaped</w>")
            }
            appendLine("    </words>")
            appendLine("  </dictionary>")
            appendLine("</component>")
        }

        val projectXmlFile = dictionariesDir.resolve("project.xml")
        val projectXml = dictionaryXml("project")
        if (!projectXmlFile.exists() || projectXmlFile.readText() != projectXml) {
            projectXmlFile.writeText(projectXml)
        }

        val userName = System.getProperty("user.name")?.takeIf { it.isNotBlank() }
        if (userName != null && userName != "project") {
            val sanitized = userName.replace('.', '_')
            val userXmlFile = dictionariesDir.resolve("$sanitized.xml")
            val userXml = dictionaryXml(userName)
            if (!userXmlFile.exists() || userXmlFile.readText() != userXml) {
                userXmlFile.writeText(userXml)
            }
        }

        val workspaceFile = layout.projectDirectory.file(".idea/workspace.xml").asFile
        if (workspaceFile.exists()) {
            val wsOriginal = workspaceFile.readText()
            val spellCheckerComponent =
                "  <component name=\"SpellCheckerSettings\" RuntimeDictionaries=\"0\" Folders=\"1\" Folder0=\"\$PROJECT_DIR$/.idea/dictionaries\" CustomDictionaries=\"1\" CustomDictionary0=\"\$PROJECT_DIR$/.idea/dictionaries/metochat.dic\" DefaultDictionary=\"project-level\" UseSingleDictionary=\"true\" transferred=\"true\" />"
            val existingComponentRegex = Regex("""[ \t]*<component name="SpellCheckerSettings"[^>]*(?:/>|>[\s\S]*?</component>)""")
            val wsUpdated = when {
                existingComponentRegex.containsMatchIn(wsOriginal) ->
                    existingComponentRegex.replace(wsOriginal) { spellCheckerComponent }
                wsOriginal.contains("</project>") ->
                    wsOriginal.replaceFirst("</project>", "$spellCheckerComponent\n</project>")
                else -> wsOriginal
            }
            if (wsUpdated != wsOriginal) {
                workspaceFile.writeText(wsUpdated)
            }
        }
    }
}

