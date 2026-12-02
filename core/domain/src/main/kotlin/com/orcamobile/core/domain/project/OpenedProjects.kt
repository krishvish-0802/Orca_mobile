package com.orcamobile.core.domain.project

import com.orcamobile.core.model.ProjectSummary
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Projects built in the engine elsewhere (a calibration test) on their way to
 * the plate: [offer] gives the path Prepare is opened with, and Prepare [take]s
 * the project, placed as it was built, instead of loading a file.
 */
@Singleton
class OpenedProjects @Inject constructor() {
    private val waiting = ConcurrentHashMap<String, ProjectSummary>()

    fun offer(project: ProjectSummary): String {
        val path = PREFIX + project.id.value
        waiting[path] = project
        return path
    }

    /** The project offered as [path], once; null for a path that is a file. */
    fun take(path: String): ProjectSummary? = waiting.remove(path)

    /** [path] names an offered project (taken or not, as after the app was restarted). */
    fun isOffered(path: String): Boolean = path.startsWith(PREFIX)

    private companion object {
        const val PREFIX = "opened:"
    }
}
