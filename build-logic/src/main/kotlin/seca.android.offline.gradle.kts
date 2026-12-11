import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.seca.buildlogic.VerifyNoNetworkPermission

/**
 * For a Seca app that must never reach the network: Seca Files today, and Seca Contacts and Seca
 * Phone whenever they want the same guarantee written down as a build failure.
 *
 * Applied after `seca.android.application`. Every variant is checked, debug included, because a
 * debug build that quietly gained the permission is how a release gains it a week later.
 */
extensions.configure<ApplicationAndroidComponentsExtension> {
    onVariants { variant ->
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val verify = tasks.register<VerifyNoNetworkPermission>("verify${name}NoNetworkPermission") {
            group = "verification"
            description = "Fails if the $name merged manifest asks for the network."
            mergedManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
        }
        tasks.named("check") { dependsOn(verify) }
        tasks.matching { it.name == "assemble$name" || it.name == "bundle$name" }
            .configureEach { dependsOn(verify) }
    }
}
