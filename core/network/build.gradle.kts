import com.codingfeline.buildkonfig.compiler.FieldSpec.Type.STRING
import java.util.Properties

plugins {
    alias(libs.plugins.metochat.kmp.library)
    alias(libs.plugins.buildkonfig)
}

kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            api(projects.core.domain)
            api(libs.supabase.auth)
            implementation(libs.koin.core)
            implementation(libs.kermit)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
        }
        jvmMain.dependencies {
            implementation(libs.ktor.client.okhttp)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
    }
}

// Supabase credentials are read from `local.properties` (git-ignored) or environment variables (CI).
// Only the publishable (anon) key may ever be used in the client. NEVER the service_role / secret key.
val localProperties = Properties().apply {
    providers.fileContents(rootProject.layout.projectDirectory.file("local.properties"))
        .asText
        .orNull
        ?.let { load(it.reader()) }
}

fun secret(name: String): String =
    localProperties.getProperty(name)?.trim()?.takeIf { it.isNotEmpty() }
        ?: providers.environmentVariable(name).orNull?.trim()?.takeIf { it.isNotEmpty() }
        ?: ""

buildkonfig {
    packageName = "com.metoly.metochat.core.network"
    objectName = "SupabaseBuildConfig"

    defaultConfigs {
        buildConfigField(STRING, "SUPABASE_URL", secret("SUPABASE_URL"))
        buildConfigField(STRING, "SUPABASE_PUBLISHABLE_KEY", secret("SUPABASE_PUBLISHABLE_KEY"))
    }
}
