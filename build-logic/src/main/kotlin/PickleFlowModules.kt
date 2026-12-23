import org.gradle.api.GradleException
import org.gradle.api.Project

/**
 * The modules settings.gradle.kts declares, as it hands them to every project: the one list of PickleFlow's modules.
 */
object PickleFlowModules {

    private const val LAYERS = "pickleflow.moduleLayers"
    private const val PUBLISHED = "pickleflow.publishedModules"

    /** Every module's project path and its layer's name, in settings order. */
    fun layers(project: Project): Map<String, String> = read(project, LAYERS)

    /** The project paths of the modules published to Maven Central, in settings order. */
    fun published(project: Project): List<String> = read(project, PUBLISHED)

    private inline fun <reified T> read(project: Project, key: String): T {
        val extra = project.extensions.extraProperties
        if (!extra.has(key)) {
            throw GradleException("'$key' is missing: settings.gradle.kts declares the modules with module(...)")
        }
        return extra.get(key) as? T ?: throw GradleException("'$key' is not a ${T::class.simpleName}")
    }
}
