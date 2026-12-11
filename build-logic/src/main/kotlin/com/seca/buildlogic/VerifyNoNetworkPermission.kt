package com.seca.buildlogic

import javax.xml.parsers.DocumentBuilderFactory
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.w3c.dom.Element

/**
 * Fails the build if the app's merged manifest asks for the network.
 *
 * The promise an offline Seca app makes is that the permission is absent, so the system refuses
 * every connection whatever the code asks for. That promise is about the *merged* manifest: a
 * library can bring `INTERNET` in through its own manifest without a line of the app changing,
 * and the first anyone would hear of it is a reviewer reading the APK. This reads the manifest
 * the APK is actually built from, after every library has been merged in.
 *
 * Only `INTERNET` opens a socket. The network-state permissions do not, but an offline app has
 * no use for them either, and their arrival is the usual sign that something network-shaped has
 * been added; they are refused too, so the question gets asked.
 */
abstract class VerifyNoNetworkPermission : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    @TaskAction
    fun verify() {
        val document = DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(mergedManifest.get().asFile)
        val requested = PermissionTags.flatMap { tag ->
            val nodes = document.getElementsByTagName(tag)
            (0 until nodes.length).mapNotNull { index ->
                (nodes.item(index) as? Element)?.getAttributeNS(ANDROID_NS, "name")
            }
        }.toSet()
        val offenders = requested.intersect(Forbidden).sorted()
        if (offenders.isNotEmpty()) {
            throw GradleException(
                "This app is meant to have no network access, and its merged manifest asks for:\n" +
                    offenders.joinToString("\n") { "  - $it" } +
                    "\nFind the library that brought it in (build/intermediates/manifest_merge_blame_file) " +
                    "and remove it with tools:node=\"remove\" only if the library truly works without it.",
            )
        }
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        val PermissionTags = listOf("uses-permission", "uses-permission-sdk-23")
        val Forbidden = setOf(
            "android.permission.INTERNET",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.CHANGE_NETWORK_STATE",
            "android.permission.ACCESS_WIFI_STATE",
        )
    }
}
