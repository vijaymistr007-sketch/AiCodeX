package com.aicode.feature.git.presentation

import android.content.Context
import com.aicode.feature.git.domain.GitRepository
import com.aicode.feature.git.domain.model.GitGraph
import com.aicode.feature.git.domain.model.GitGraphRef
import com.aicode.feature.git.domain.model.GitStatus
import com.aicode.feature.git.domain.model.GraphCommit
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GitViewModelTest {
    private val repo = mockk<GitRepository>()
    private val context = mockk<Context>(relaxed = true)
    private var selected: String? = null
    private val refs = GitRepository.AllRefs(emptyList(), emptyList(), emptyMap())

    @Before fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
        every { repo.notReadyHint() } returns null
        every { repo.workspaceRoot() } returns "/ws"
        every { repo.currentRepoPath } answers { selected }
        every { repo.setRepoPath(any()) } answers { selected = firstArg() }
        every { repo.listSubdirectories() } returns listOf("/ws/a", "/ws/b")
        coEvery { repo.discoverRepos() } returns listOf("/ws/a", "/ws/b")
        coEvery { repo.status() } answers {
            GitStatus(selected!!, 0, 0, emptyList(), emptyList(), emptyList())
        }
        coEvery { repo.localRefsOnly() } returns emptyMap()
        coEvery { repo.hasRemote() } returns false
        coEvery { repo.getUserName() } returns "Tester"
        coEvery { repo.graph(any(), any()) } returns GitGraph.EMPTY
        coEvery { repo.loadAllRefs() } returns refs
    }

    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun lateReadsCannotRepopulateStateAfterSwitchingAwayAndBack() = runTest {
        val late = CompletableDeferred<Unit>()
        coEvery { repo.untrackedFilesIn("dir/") } coAnswers {
            withContext(NonCancellable) { late.await() }
            listOf("dir/old.txt")
        }
        val vm = GitViewModel(repo, context, mockk())
        runCurrent()
        vm.toggleUntrackedDir("dir/")
        runCurrent()
        vm.switchRepo("/ws/b")
        runCurrent()
        assertEquals("/ws/b", vm.state.value.status?.branch)
        vm.switchRepo("/ws/a")
        runCurrent()
        late.complete(Unit)
        runCurrent()
        assertEquals("/ws/a", vm.state.value.currentRepo)
        assertTrue(vm.state.value.untrackedDirFiles.isEmpty())
        assertFalse(vm.state.value.loading)
    }

    @Test fun branchLabelsDoNotFetchHistoryOrOverwriteAPage() = runTest {
        val first = GraphCommit("1", "1", "A", "", "first", parents = listOf("2"))
        val second = first.copy(hash = "2", parents = emptyList())
        val initial = GitGraph.EMPTY.copy(commits = listOf(first), lanes = mapOf("1" to 0), hasMore = true)
        val tag = GitGraphRef("v1", isBranch = false, isCurrent = false, isRemote = false)
        val next = CompletableDeferred<Unit>()
        coEvery { repo.graph(any(), any()) } returns initial
        coEvery { repo.loadAllRefs() } returns refs.copy(refsByCommit = mapOf("2" to listOf(tag)))
        coEvery { repo.graphAppend(any(), any(), any()) } coAnswers {
            next.await()
            initial.copy(commits = listOf(first, second), lanes = mapOf("1" to 0, "2" to 0), hasMore = false)
        }
        val vm = GitViewModel(repo, context, mockk())
        runCurrent()
        coVerify(exactly = 0) { repo.graphAppend(any(), any(), any()) }
        assertTrue(vm.state.value.graph.refs.isEmpty())
        vm.loadMoreCommits()
        runCurrent()
        next.complete(Unit)
        runCurrent()
        assertEquals(listOf(tag), vm.state.value.graph.refs["2"])
        assertEquals(2, vm.state.value.commits.size)
        assertFalse(vm.state.value.graph.hasMore)
    }

    @Test fun checkoutBlocksRepositorySwitchUntilTheSnapshotIsReady() = runTest {
        val done = CompletableDeferred<Unit>()
        coEvery { repo.checkout("feature", false) } coAnswers { done.await(); "" }
        coEvery { repo.isRepo() } returns true
        val vm = GitViewModel(repo, context, mockk())
        runCurrent()
        vm.checkoutBranch("feature")
        runCurrent()
        vm.switchRepo("/ws/b")
        runCurrent()
        assertEquals("/ws/a", selected)
        done.complete(Unit)
        runCurrent()
        assertFalse(vm.state.value.operationInProgress)
        vm.switchRepo("/ws/b")
        runCurrent()
        assertEquals("/ws/b", selected)
    }
}
