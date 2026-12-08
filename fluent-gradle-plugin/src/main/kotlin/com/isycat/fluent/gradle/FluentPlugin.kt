package com.isycat.fluent.gradle

import com.isycat.fluent.codegen.FluentCodegen
import com.isycat.fluent.codegen.FluentCodegenConfig
import com.isycat.fluent.codegen.FluentCodegenException
import com.isycat.fluent.codegen.FluentMode
import com.isycat.fluent.codegen.FluentSource
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Named
import org.gradle.api.NamedDomainObjectContainer
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinProjectExtension
import java.util.Properties
import javax.inject.Inject

/**
 * `fluent { }`: one entry per generated accessor object.
 *
 * ```
 * fluent {
 *     bundles.register("strings") {
 *         packageName.set("com.example.l10n")
 *         locale.set("en-US")            // the reference locale; also the baked one
 *         mode.set(FluentMode.LIVE)      // or BAKED, or SWAPPABLE (interface + class per locale + live class)
 *         locales.set(listOf("de", "fr")) // optional: compile only these (plus the reference); default all
 *     }
 * }
 * ```
 *
 * Sources are read from `src/fluent/<bundle name>/<locale>/` (`.ftl` files at any depth) unless `sourceDir` says otherwise.
 * `-Pfluent.bake=<locale>` bakes that locale into every bundle for one build (e.g. a release per language).
 * `-Pfluent.locales=de,fr` compiles only those locales (plus each reference) into every bundle for one build.
 */
abstract class FluentExtension @Inject constructor(project: Project) {
    val bundles: NamedDomainObjectContainer<FluentBundleSpec> =
        project.objects.domainObjectContainer(FluentBundleSpec::class.java)

    /** Adds `com.isycat:fluent-core` (the plugin's own version) to the main source set. Default true. */
    abstract val addRuntimeDependency: Property<Boolean>
}

abstract class FluentBundleSpec @Inject constructor(private val name: String) : Named {
    override fun getName(): String = name

    abstract val packageName: Property<String>

    /** Defaults to the bundle name, capitalized. */
    abstract val objectName: Property<String>

    /** Holds one directory per locale with `.ftl` files in it. */
    abstract val sourceDir: DirectoryProperty

    /** The reference locale: its messages define the accessors. In baked mode, the locale compiled in. */
    abstract val locale: Property<String>

    abstract val mode: Property<FluentMode>

    abstract val useIsolating: Property<Boolean>

    /** Live mode: embed every locale's sources in the generated code. Default true. */
    abstract val embedResources: Property<Boolean>

    /** `public` or `internal`. */
    abstract val visibility: Property<String>

    /**
     * The locales to compile (and embed), so a build ships only what it lists; the reference [locale] is always
     * included. Unset compiles every locale directory. A listed locale without `.ftl` files fails the build.
     */
    abstract val locales: ListProperty<String>
}

@CacheableTask
abstract class FluentGenerateTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDir: DirectoryProperty

    @get:Input
    abstract val packageName: Property<String>

    @get:Input
    abstract val objectName: Property<String>

    @get:Input
    abstract val locale: Property<String>

    @get:Input
    abstract val mode: Property<FluentMode>

    @get:Input
    abstract val useIsolating: Property<Boolean>

    @get:Input
    abstract val embedResources: Property<Boolean>

    @get:Input
    abstract val visibility: Property<String>

    @get:Input
    @get:Optional
    abstract val locales: ListProperty<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val root = sourceDir.get().asFile
        val sources = root.listFiles { f -> f.isDirectory }.orEmpty().sortedBy { it.name }.flatMap { localeDir ->
            localeDir.walkTopDown().filter { it.isFile && it.name.endsWith(".ftl") }.sortedBy { it.path }.map {
                FluentSource(localeDir.name, it.relativeTo(localeDir).invariantSeparatorsPath, it.readText())
            }.toList()
        }
        val config = FluentCodegenConfig(
            packageName = packageName.get(),
            objectName = objectName.get(),
            mode = mode.get(),
            locale = locale.get(),
            useIsolating = useIsolating.get(),
            embedResources = embedResources.get(),
            visibility = visibility.get(),
            locales = locales.orNull?.takeIf { it.isNotEmpty() },
        )
        val result = try {
            FluentCodegen(config).generate(sources)
        } catch (e: FluentCodegenException) {
            throw GradleException(e.message ?: "Fluent code generation failed", e)
        }
        result.warnings.forEach { logger.warn("fluent: $it") }
        val out = outputDir.get().asFile
        out.deleteRecursively()
        for ((path, code) in result.files) {
            val file = out.resolve(path)
            file.parentFile.mkdirs()
            file.writeText(code)
        }
    }
}

class FluentPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        val ext = project.extensions.create("fluent", FluentExtension::class.java, project)
        ext.addRuntimeDependency.convention(true)
        val bake = project.findProperty("fluent.bake")?.toString()?.takeIf { it.isNotBlank() }
        val onlyLocales = project.findProperty("fluent.locales")?.toString()
            ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.takeIf { it.isNotEmpty() }

        ext.bundles.all { spec ->
            spec.objectName.convention(spec.name.replaceFirstChar { it.uppercase() })
            spec.sourceDir.convention(project.layout.projectDirectory.dir("src/fluent/${spec.name}"))
            spec.mode.convention(FluentMode.LIVE)
            spec.useIsolating.convention(true)
            spec.embedResources.convention(true)
            spec.visibility.convention("public")
            val task = project.tasks.register(
                "generate${spec.name.replaceFirstChar { it.uppercase() }}Fluent",
                FluentGenerateTask::class.java,
            ) { t ->
                t.group = "fluent"
                t.description = "Generates Kotlin accessors for the ${spec.name} Fluent messages"
                t.sourceDir.set(spec.sourceDir)
                t.packageName.set(spec.packageName)
                t.objectName.set(spec.objectName)
                t.locale.set(if (bake != null) project.provider { bake } else spec.locale)
                t.mode.set(if (bake != null) project.provider { FluentMode.BAKED } else spec.mode)
                t.useIsolating.set(spec.useIsolating)
                t.embedResources.set(spec.embedResources)
                t.visibility.set(spec.visibility)
                if (onlyLocales != null) t.locales.set(onlyLocales) else t.locales.set(spec.locales)
                t.outputDir.set(project.layout.buildDirectory.dir("generated/fluent/${spec.name}/kotlin"))
            }
            val generated = task.flatMap { it.outputDir }
            project.plugins.withId("org.jetbrains.kotlin.multiplatform") {
                project.extensions.getByType(KotlinMultiplatformExtension::class.java)
                    .sourceSets.getByName("commonMain").kotlin.srcDir(generated)
            }
            for (id in listOf("org.jetbrains.kotlin.jvm", "org.jetbrains.kotlin.android", "org.jetbrains.kotlin.js")) {
                project.plugins.withId(id) {
                    project.extensions.getByType(KotlinProjectExtension::class.java)
                        .sourceSets.getByName("main").kotlin.srcDir(generated)
                }
            }
        }

        project.afterEvaluate {
            if (!ext.addRuntimeDependency.get() || ext.bundles.isEmpty()) return@afterEvaluate
            val coordinates = "com.isycat:fluent-core:${pluginVersion()}"
            val configuration = when {
                project.plugins.hasPlugin("org.jetbrains.kotlin.multiplatform") -> "commonMainImplementation"
                else -> "implementation"
            }
            if (project.configurations.findByName(configuration) != null) {
                project.dependencies.add(configuration, coordinates)
            }
        }
    }

    private fun pluginVersion(): String {
        val props = Properties()
        FluentPlugin::class.java.getResourceAsStream("/fluent-plugin.properties")?.use { props.load(it) }
        return props.getProperty("version") ?: error("fluent-plugin.properties missing")
    }
}
