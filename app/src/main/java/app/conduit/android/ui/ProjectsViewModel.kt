package app.conduit.android.ui

import app.conduit.android.data.tr
import app.conduit.android.data.trf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.conduit.android.data.BotWorkStore
import app.conduit.android.data.ChatCategoriesStore
import app.conduit.android.data.CredentialStore
import app.conduit.android.data.ProjectAcrossProfiles
import app.conduit.android.data.ProjectOrder
import app.conduit.android.data.ProjectSort
import app.conduit.android.data.SessionManagement
import app.conduit.android.net.RpcError
import app.conduit.android.net.dashboardErrorMessage
import app.conduit.android.net.runCatchingDashboard
import app.conduit.android.proto.SessionSummary
import app.conduit.android.data.ProjectsManagement
import app.conduit.android.proto.ProjectProfileLanes
import app.conduit.android.proto.ProjectSessionLane
import app.conduit.android.proto.ProjectSummary
import app.conduit.android.proto.WorkspaceFolders
import app.conduit.android.net.SocketState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the Projects list shows. */
data class ProjectsUiState(
    val projects: List<ProjectSummary> = emptyList(),
    val loading: Boolean = true,
    val loadFailed: Boolean = false,
    /** Project `listId`s with a chat the user hasn't seen (plan2.md §12). */
    val unread: Set<String> = emptySet(),
    val profiles: List<String> = emptyList(),
    val currentProfile: String = "default",
    /** What the search field holds. */
    val query: String = "",
    /** The order the sort button picked (iOS `ProjectOrder.sort`). */
    val sort: ProjectSort = ProjectSort.Recent,
    /** A rename or delete is on the wire: both stay off meanwhile (iOS `isProjectMutationInFlight`). */
    val mutating: Boolean = false,
    /** Why the last rename or delete failed. */
    val error: String? = null,
    /** Reactive set of known bot workstream session IDs to keep unlisted from project lanes. */
    val workstreamSessionIds: Set<String> = emptySet(),
) {
    /** The rows the list draws: the search's matches, in the picked order (iOS `displayedProjects`). */
    val shown: List<ProjectSummary>
        get() = ProjectOrder.search(ProjectOrder.arranged(projects, sort), query)

    /** Whether a search is typed (iOS `isSearching`). */
    val isSearching: Boolean get() = query.isNotBlank()
}

/** One project's page: its profile's lanes, then every other profile's in the same folder. */
data class ProjectPageState(
    val project: ProjectSummary,
    val parts: List<ProjectProfileLanes> = emptyList(),
    val loading: Boolean = true,
    val failed: Boolean = false,
    /** Known workstream session IDs to keep unlisted from project lanes. */
    val workstreamSessionIds: Set<String> = emptySet(),
) {
    /** The folders across profiles, merged (iOS `ProjectAcrossProfiles.lanes`). */
    fun lanes(
        filter: String? = null,
        workstreamIds: Set<String> = workstreamSessionIds,
    ): List<ProjectSessionLane> =
        ProjectAcrossProfiles.lanes(parts, filter, workstreamIds)

    /** The profiles with chats here, when there are two or more (iOS `mixedProfiles`). */
    val mixedProfiles: List<String>
        get() = ProjectAcrossProfiles.profilesWithChats(parts).takeIf { it.size > 1 }.orEmpty()
}

/** What the New Project sheet's Create came to. */
sealed interface ProjectCreateOutcome {
    data class Created(val project: ProjectSummary) : ProjectCreateOutcome
    data class Failed(val message: String?) : ProjectCreateOutcome
}

/**
 * The Projects list and a project's page (plan 2, task 2.7 slice B): the
 * profile's `projects.tree`, a page that gathers every profile's chats in
 * the same folder (`ProjectAcrossProfiles`), and making a project from a
 * folder. No Android Context; dependencies come through the constructor.
 */
class ProjectsViewModel(
    private val connection: ConduitConnection,
    private val credentialStore: CredentialStore,
    private val botWorkStore: BotWorkStore? = null,
    /** App-scoped chat categories; null = feature off, as tests keep it. */
    private val categoryStore: ChatCategoriesStore? = null,
) : ViewModel() {

    private val _state = MutableStateFlow(ProjectsUiState())
    val state: StateFlow<ProjectsUiState> = _state.asStateFlow()

    init {
        // A saved sign-in's socket opens later; Projects loads then, as iOS
        // waits for the gateway before saying "No Projects".
        viewModelScope.launch {
            connection.reconnected.collect { reload() }
        }
        // Observe BotWorkStore reactively so project lanes drop newly discovered workstreams
        // even when workstreams finish loading after a project page was already opened.
        botWorkStore?.let { store ->
            _state.update { it.copy(workstreamSessionIds = store.allWorkstreamSessionIds()) }
            viewModelScope.launch {
                var lastGeneration = store.state.value.workstreamsGeneration
                store.state.collect { workState ->
                    if (workState.workstreamsGeneration != lastGeneration ||
                        workState.workstreamSessionIds != _state.value.workstreamSessionIds
                    ) {
                        lastGeneration = workState.workstreamsGeneration
                        _state.update { it.copy(workstreamSessionIds = workState.workstreamSessionIds) }
                    }
                }
            }
        }
        reload()
    }

    /** The profile the dashboard runs as. */
    val currentProfile: String
        get() = connection.savedCredentials()?.profile
            ?: credentialStore.load()?.profile
            ?: _state.value.currentProfile

    /** Read the projects list, its unread dots and the profiles a page can gather. */
    fun reload() {
        if (connection.state.value != SocketState.Open) {
            _state.update { it.copy(loading = true) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(loading = true, loadFailed = false) }
            try {
                val projects = connection.projects()
                val profiles = runCatchingDashboard { connection.profiles() }.getOrDefault(emptyList())
                _state.update {
                    it.copy(
                        projects = projects,
                        profiles = profiles.ifEmpty { listOf(currentProfile) },
                        currentProfile = currentProfile,
                        unread = ProjectAcrossProfiles.projectsWithUnread(projects),
                        loading = false,
                        loadFailed = false,
                    )
                }
            } catch (t: CancellationException) {
                throw t
            } catch (t: Throwable) {
                if (isSocketDown(t) && connection.state.value != SocketState.Open) {
                    _state.update { it.copy(loading = true, loadFailed = false, error = null) }
                    return@launch
                }
                // A failed read keeps what the list showed; the page offers Try Again.
                // With a list already on screen, its failure is the banner's to show.
                _state.update { s ->
                    s.copy(
                        loading = false,
                        loadFailed = true,
                        error = if (s.projects.isEmpty()) s.error else dashboardErrorMessage(t),
                    )
                }
            }
        }
    }

    /** Pull-to-refresh. */
    fun refresh() = reload()

    fun setQuery(query: String) = _state.update { it.copy(query = query) }

    fun setSort(sort: ProjectSort) = _state.update { it.copy(sort = sort) }

    fun dismissError() = _state.update { it.copy(error = null) }

    /**
     * A project can be renamed or deleted when it isn't Home or a repo Hermes
     * found itself, and, under All, only in the profile in use (iOS
     * `isProjectEditable`, AppState+Projects.swift:215-222).
     */
    fun isEditable(project: ProjectSummary): Boolean {
        if (!ProjectsManagement.isEditable(project)) return false
        val owner = project.listedProfile
        return owner == null || owner.equals(currentProfile, ignoreCase = true)
    }

    /** `projects.update {id, name}` (iOS `renameProject`). True when Hermes took it. */
    suspend fun renameProject(project: ProjectSummary, name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || _state.value.mutating || !isEditable(project)) return false
        _state.update { it.copy(mutating = true, error = null) }
        return try {
            connection.renameProject(project.id, trimmed)
            _state.update { s ->
                s.copy(projects = s.projects.map { if (it.id == project.id) it.copy(title = trimmed) else it })
            }
            reload()
            true
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            _state.update { it.copy(error = mutationError("rename", project, t)) }
            false
        } finally {
            _state.update { it.copy(mutating = false) }
        }
    }

    /** `projects.delete {id}`: the record goes; folders, files and chats stay (iOS `deleteProject`). */
    suspend fun deleteProject(project: ProjectSummary): Boolean {
        if (_state.value.mutating || !isEditable(project)) return false
        _state.update { it.copy(mutating = true, error = null) }
        return try {
            connection.deleteProject(project.id)
            _state.update { s -> s.copy(projects = s.projects.filterNot { it.id == project.id }) }
            reload()
            true
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            _state.update { it.copy(error = mutationError("delete", project, t)) }
            false
        } finally {
            _state.update { it.copy(mutating = false) }
        }
    }

    /** iOS words: a Hermes without the verb says so once; else "Could not rename X: reason". */
    private fun mutationError(verb: String, project: ProjectSummary, t: Throwable): String {
        if (t is RpcError && t.code == METHOD_NOT_FOUND) return tr("This Hermes version can't rename or delete projects.")
        return "Could not $verb ${project.title}: ${reason(t)}"
    }

    /** `session.title`-style rename of a chat on a project's page (iOS `renameSession`). */
    suspend fun renameSession(session: SessionSummary, title: String): Boolean {
        val normalized = SessionManagement.normalizedTitle(title, session.title) ?: return false
        return try {
            connection.renameSession(session.id, normalized)
            true
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            _state.update { it.copy(error = trf("Could not rename this conversation: %s", reason(t))) }
            false
        }
    }

    /** Delete a chat on a project's page; the page reads again after (iOS `deleteSession`). */
    suspend fun deleteSession(session: SessionSummary): Boolean {
        val profile = session.profile?.takeIf { it.isNotBlank() } ?: currentProfile
        val dashboard = categoryStore?.dashboardId
        return try {
            connection.deleteSession(session.id, profile)
            categoryStore?.forgetChat(session.pinIds, profile, dashboard)
            true
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            _state.update { it.copy(error = trf("Could not delete this conversation: %s", reason(t))) }
            false
        }
    }

    /**
     * A project's page: the project's own profile first, then the same
     * folder's project in every other profile with chats there
     * (iOS `V2ProjectPage.reload`, AppState+ProjectProfiles.swift:138-195).
     */
    suspend fun loadPage(project: ProjectSummary): ProjectPageState {
        val owner = project.listedProfile ?: currentProfile
        val detail = try {
            connection.projectSessions(project.id, owner)
        } catch (t: CancellationException) {
            throw t
        } catch (_: Throwable) {
            null
        }
        val others = try {
            connection.profiles().filterNot { it.equals(owner, ignoreCase = true) }
        } catch (t: CancellationException) {
            throw t
        } catch (_: Throwable) {
            emptyList()
        }
        val parts = mutableListOf<ProjectProfileLanes>()
        if (detail != null) {
            parts += ProjectProfileLanes(owner, detail.lanes)
        }
        for (profile in others) {
            try {
                val match = ProjectAcrossProfiles.match(project, connection.projects(profile)) ?: continue
                val other = connection.projectSessions(match.id, profile) ?: continue
                if (other.lanes.isEmpty()) continue
                parts += ProjectProfileLanes(profile, other.lanes)
            } catch (t: CancellationException) {
                throw t
            } catch (_: Throwable) {
                // A profile that can't answer is left out; the others still show.
            }
        }
        return ProjectPageState(
            project = project.copy(title = detail?.title ?: project.title),
            parts = parts,
            loading = false,
            failed = detail == null && parts.none { it.sessionCount > 0 },
            workstreamSessionIds = _state.value.workstreamSessionIds.ifEmpty {
                botWorkStore?.allWorkstreamSessionIds().orEmpty()
            },
        )
    }

    /** Why a new project can't be made as it stands, or null (iOS `projectCreationProblem`). */
    fun creationProblem(name: String, folders: List<String>): String? =
        ProjectsManagement.creationProblem(name, folders, _state.value.projects)

    /** `projects.create`: the project goes to the profile in use (iOS `createProject`). */
    suspend fun createProject(name: String, folders: List<String>): ProjectCreateOutcome {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || folders.isEmpty()) return ProjectCreateOutcome.Failed(null)
        creationProblem(trimmed, folders)?.let { return ProjectCreateOutcome.Failed(it) }
        return try {
            val project = connection.createProject(trimmed, folders)
            if (project == null) {
                ProjectCreateOutcome.Failed(tr("Hermes could not create this project."))
            } else {
                reload()
                ProjectCreateOutcome.Created(project)
            }
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            ProjectCreateOutcome.Failed(dashboardErrorMessage(t))
        }
    }

    /** Hermes' folders from [path], for the folder picker. */
    suspend fun folders(path: String): WorkspaceFolders =
        runCatchingDashboard { connection.workspaceFolders(path, currentProfile) }
            .getOrElse { WorkspaceFolders(error = dashboardErrorMessage(it)) }

    /** A new folder in [folder], then its path (iOS `makeProjectFolder`). */
    suspend fun makeFolder(folder: String, name: String): String? =
        runCatchingDashboard { connection.makeFolder(folder, folder, name, currentProfile) }.getOrNull()

    private fun reason(t: Throwable): String = dashboardErrorMessage(t)

    private companion object {
        /** JSON-RPC "method not found". */
        const val METHOD_NOT_FOUND = -32601
    }
}
