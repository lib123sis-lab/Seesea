/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import org.gradle.api.DefaultTask
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.logging.LogLevel
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.tasks.Delete
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.kotlin.dsl.create
import org.gradle.kotlin.dsl.task
import org.gradle.work.ChangeType
import org.gradle.work.Incremental
import org.gradle.work.InputChanges
import org.jetbrains.kotlin.com.google.common.hash.Hashing
import org.jetbrains.kotlin.com.google.common.io.ByteSource
import java.io.File
import kotlin.collections.set

interface DataDescriptorPluginExtension {
    /**
     * paths relative to asset dir to be excluded
     */
    val excludes: ListProperty<String>

    /**
     * symlinks to create after copying files
     * target -> source
     */
    val symlinks: MapProperty<String, String>
}

/**
 * Add task generateDataDescriptor
 */
class DataDescriptorPlugin : Plugin<Project> {

    companion object {
        const val TASK = "generateDataDescriptor"
        const val CLEAN_TASK = "cleanDataDescriptor"
        const val FILE_NAME = "descriptor.json"
    }

    override fun apply(target: Project) {
        val extension = target.extensions.create<DataDescriptorPluginExtension>(TASK)
        extension.excludes.convention(listOf())
        extension.symlinks.convention(mapOf())
        target.task<DataDescriptorTask>(TASK) {
            inputDir.set(target.assetsDir)
            outputFile.set(target.assetsDir.resolve(FILE_NAME))
            excludes.set(extension.excludes)
            symlinks.set(extension.symlinks)
        }
        target.task<Delete>(CLEAN_TASK) {
            delete(target.assetsDir.resolve(FILE_NAME))
        }.also {
            target.cleanTask.dependsOn(it)
        }
    }

    abstract class DataDescriptorTask : DefaultTask() {
        @Serializable
        data class DataDescriptor(
            val sha256: String,
            val files: Map<String, String>,
            val symlinks: Map<String, String> = mapOf()
        )

        @get:Incremental
        @get:PathSensitive(PathSensitivity.RELATIVE)
        @get:InputDirectory
        abstract val inputDir: DirectoryProperty

        @get:Input
        abstract val excludes: ListProperty<String>

        @get:Input
        abstract val symlinks: MapProperty<String, String>

        @get:OutputFile
        abstract val outputFile: RegularFileProperty

        private val file by lazy { outputFile.get().asFile }

        private fun serialize(files: Map<String, String>, symlinks: Map<String, String>) {
            if (symlinks.keys.intersect(files.keys).isNotEmpty())
                throw IllegalArgumentException("Symlink target cannot be path in files")
            val descriptor = DataDescriptor(
                Hashing.sha256()
                    .hashString(
                        (files + symlinks).toSortedMap().entries.joinToString { it.key + it.value },
                        Charsets.UTF_8
                    ).toString(),
                files,
                symlinks
            )
            file.writeText(json.encodeToString(descriptor))
        }

        private fun deserialize(): Map<String, String> =
            json.decodeFromString<DataDescriptor>(file.readText()).files

        companion object {
            fun sha256(file: File): String =
                ByteSource.wrap(file.readBytes()).hash(Hashing.sha256()).toString()
        }

        @TaskAction
        fun execute(inputChanges: InputChanges) {
            fun isExcluded(path: String) = excludes.get().any {
                val prefix = it.trimEnd('/')
                path == prefix || path.startsWith("$prefix/")
            }
            val map =
                (inputChanges.isIncremental && file.exists())
                    .takeIf { it }
                    ?.runCatching {
                        deserialize()
                            // remove all old dirs
                            .filter { (path, hash) -> hash.isNotBlank() && !isExcluded(path) }
                            .toMutableMap()
                    }
                    ?.getOrNull()
                    ?: mutableMapOf()

            fun File.allParents(): List<File> =
                if (parentFile == null || parentFile.invariantSeparatorsPath in map)
                    listOf()
                else
                    listOf(parentFile) + parentFile.allParents()
            inputChanges.getFileChanges(inputDir).forEach { change ->
                // Only the root descriptor.json is the output itself; nested assets such as
                // usr/share/fcitx5/pinyin/descriptor.json are ordinary inputs and must be listed.
                if (change.normalizedPath == FILE_NAME)
                    return@forEach
                logger.log(LogLevel.DEBUG, "${change.changeType}: ${change.normalizedPath}")
                val relativeFile = change.file.relativeTo(file.parentFile)
                val key = relativeFile.path.replace(File.separatorChar, '/')
                if (change.changeType == ChangeType.REMOVED || isExcluded(key)) {
                    map.remove(key)
                } else {
                    map[key] = sha256(change.file)
                }
            }
            // calculate dirs
            inputDir.asFileTree.filter {
                !isExcluded(it.relativeTo(file.parentFile).path.replace(File.separatorChar, '/'))
            }.forEach {
                it.relativeTo(file.parentFile).allParents().forEach { p ->
                    map[p.invariantSeparatorsPath] = ""
                }
            }
            serialize(map.toSortedMap(), symlinks.get())
        }
    }
}
