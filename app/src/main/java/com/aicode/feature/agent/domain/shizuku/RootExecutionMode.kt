package com.aicode.feature.agent.domain.shizuku

import com.aicode.feature.agent.domain.permission.ShellCommandParser
import java.io.File

enum class RootExecutionMode {
    CONFIRM_EACH,
    WORKSPACE_ONLY,
    FULL_ACCESS
}

internal object RootWorkspaceCommandPolicy {
    private val lsOptions = setOf("-a", "-l", "-h", "-1", "-d", "-al", "-la", "-ahl", "-lah")
    private val catOptions = setOf("-n", "-b", "-s", "-A", "-E", "-T", "-v", "-e", "-t")
    private val grepOptions = setOf("-i", "-n", "-v", "-E", "-F", "-H", "-h", "-o", "-w", "-x")
    fun allows(command: String, workspaceRoot: String): Boolean {
        if (workspaceRoot.isBlank() || command.any { it in ";|&<>" }) return false
        val analysis = ShellCommandParser.analyze(command)
        if (!analysis.analyzable || analysis.hasUnsafeOutputRedirect || analysis.segments.size != 1) return false
        val tokens = analysis.segments.single()
        if (tokens.isEmpty() || tokens.first().matches(Regex("^[A-Za-z_][A-Za-z0-9_]*=.*$"))) return false
        val root = runCatching { File(workspaceRoot).canonicalFile }.getOrNull() ?: return false
        if (!root.isDirectory) return false
        val program = tokens.first().takeIf { it.matches(Regex("[A-Za-z0-9_-]+")) } ?: return false
        val args = tokens.drop(1)
        val paths = when (program) {
            "ls" -> lsPaths(args) ?: return false
            "cat" -> readPaths(args, catOptions) ?: return false
            "head", "tail" -> sizedReadPaths(args) ?: return false
            "wc" -> readPaths(args, setOf("-l", "-w", "-c", "-m", "-L")) ?: return false
            "grep", "egrep", "fgrep", "rg" -> grepPaths(program, args) ?: return false
            "diff", "cmp" -> args.takeIf {
                it.size == 2 && it.none { arg ->
                    arg.startsWith('-') || arg.any { c -> c in "*$?[]`{}" } || '$' in arg || arg.startsWith('~')
                }
            } ?: return false
            else -> return false
        }
        if (paths.isEmpty() && program != "ls") return false
        return paths.all { path -> insideWorkspace(root, path) }
    }

    private fun lsPaths(args: List<String>): List<String>? = parsePaths(args, lsOptions, allowNoPaths = true)

    private fun readPaths(args: List<String>, allowedOptions: Set<String>): List<String>? =
        parsePaths(args, allowedOptions, allowNoPaths = false)

    private fun parsePaths(args: List<String>, allowedOptions: Set<String>, allowNoPaths: Boolean): List<String>? {
        val paths = mutableListOf<String>()
        var options = true
        for (arg in args) {
            if (options && arg == "--") {
                options = false
                continue
            }
            if (options && arg.startsWith('-')) {
                if (arg !in allowedOptions) return null
            } else {
                if (arg.any { it in "*$?[]`{}" } || '$' in arg || arg.startsWith('~')) return null
                paths += arg
            }
        }
        return paths.takeIf { allowNoPaths || it.isNotEmpty() }
    }

    private fun sizedReadPaths(args: List<String>): List<String>? {
        val paths = mutableListOf<String>()
        var index = 0
        while (index < args.size) {
            val arg = args[index]
            when {
                arg == "--" -> {
                    paths += args.drop(index + 1).takeIf { rest -> rest.isNotEmpty() && rest.none { it.startsWith('-') } } ?: return null
                    break
                }
                arg in setOf("-n", "-c") -> {
                    val count = args.getOrNull(index + 1)?.toLongOrNull() ?: return null
                    if (count !in 0..1_000_000) return null
                    index += 2
                    continue
                }
                arg.matches(Regex("-[nc][0-9]{1,7}")) -> {
                    if (arg.drop(2).toLongOrNull()?.let { it in 0..1_000_000 } != true) return null
                    index++
                    continue
                }
                arg.startsWith('-') -> return null
                else -> paths += arg
            }
            index++
        }
        return paths.takeIf { it.isNotEmpty() && it.none { path -> path.any { c -> c in "*$?[]`{}" } || '$' in path || path.startsWith('~') } }
    }

    private fun grepPaths(program: String, args: List<String>): List<String>? {
        val allowed = if (program == "rg") grepOptions + setOf("--no-heading") else grepOptions
        val operands = mutableListOf<String>()
        var index = 0
        var options = true
        var patternSeen = false
        while (index < args.size) {
            val arg = args[index]
            if (options && arg == "--") {
                options = false
                index++
                continue
            }
            if (options && arg in setOf("-e", "-m")) {
                val value = args.getOrNull(index + 1) ?: return null
                if (value.any { it in "*$?[]`{}" } || '$' in value || value.startsWith('~')) return null
                if (arg == "-m" && value.toLongOrNull()?.let { it in 0..1_000_000 } != true) return null
                if (arg == "-e") patternSeen = true
                index += 2
                continue
            }
            if (options && arg.startsWith('-')) {
                if (arg !in allowed) return null
                index++
                continue
            }
            if (!patternSeen) {
                if (arg.any { it in "*$?[]`{}" } || '$' in arg || arg.startsWith('~')) return null
                patternSeen = true
            } else {
                if (arg.any { it in "*$?[]`{}" } || '$' in arg || arg.startsWith('~')) return null
                operands += arg
            }
            index++
        }
        return operands.takeIf { patternSeen && it.isNotEmpty() }
    }

    private fun insideWorkspace(root: File, path: String): Boolean {
        if (path.isBlank() || path.any(Char::isISOControl)) return false
        val target = runCatching {
            val file = if (path.startsWith('/')) File(path) else File(root, path)
            file.canonicalFile
        }.getOrNull() ?: return false
        return target == root || target.toPath().startsWith(root.toPath())
    }

    fun workingDirectoryCommand(command: String, workspaceRoot: String): String {
        require(allows(command, workspaceRoot))
        val root = File(workspaceRoot).canonicalPath
        val quotedRoot = "'${root.replace("'", "'\\''")}'"
        return "cd $quotedRoot && PATH=/system/bin:/system/xbin:/vendor/bin $command"
    }
}