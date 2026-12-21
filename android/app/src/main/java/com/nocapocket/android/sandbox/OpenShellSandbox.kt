package com.nocapocket.android.sandbox

import android.content.Context
import com.nocapocket.android.model.AgentActionType
import com.nocapocket.android.model.AgentStep
import com.nocapocket.android.model.NetworkPolicyMode
import com.nocapocket.android.model.OpenShellPolicy
import com.nocapocket.android.model.PolicyDecision
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class PolicyEvaluation(
    val decision: PolicyDecision,
    val reason: String
)

data class ShellExecResult(
    val exitCode: Int,
    val output: String
)

/**
 * Native Android OpenShell Sandbox enforcing path jailing, destructive command
 * approval gates, and network isolation policies.
 */
class OpenShellSandbox(context: Context) {

    val sandboxRoot: File = File(context.filesDir, "openshell").apply {
        mkdirs()
        File(this, "sandbox").mkdirs()
        File(this, "documents").mkdirs()
        File(this, "tmp").mkdirs()
    }

    init {
        val readme = File(sandboxRoot, "sandbox/README.md")
        if (!readme.exists()) {
            readme.writeText(
                "# NOCA Pocket Android OpenShell Sandbox\n\n" +
                    "All agent file writes are confined strictly inside ${sandboxRoot.absolutePath}.\n"
            )
        }
    }

    fun evaluateStep(step: AgentStep, policy: OpenShellPolicy): PolicyEvaluation {
        return when (step.type) {
            AgentActionType.OBSERVE, AgentActionType.PLAN, AgentActionType.RESPOND -> {
                PolicyEvaluation(PolicyDecision.ALLOWED, "Read-only reasoning permitted inside OpenShell.")
            }

            AgentActionType.UI_TAP,
            AgentActionType.UI_LONG_PRESS,
            AgentActionType.UI_TYPE,
            AgentActionType.UI_SCROLL,
            AgentActionType.WAIT,
            AgentActionType.GLOBAL_NAV -> {
                if (!policy.allowUiAutomation) {
                    PolicyEvaluation(
                        PolicyDecision.BLOCKED,
                        "Blocked by OpenShell: Accessibility UI automation is disabled."
                    )
                } else {
                    PolicyEvaluation(PolicyDecision.ALLOWED, "Android Accessibility action permitted.")
                }
            }

            AgentActionType.APP_LAUNCH,
            AgentActionType.GEMINI_HANDOFF,
            AgentActionType.DEVICE_CONTROL,
            AgentActionType.OPEN_URL,
            AgentActionType.SET_ALARM,
            AgentActionType.SET_TIMER,
            AgentActionType.SEND_SMS,
            AgentActionType.DIAL_PHONE -> {
                if (!policy.allowAppIntents) {
                    PolicyEvaluation(
                        PolicyDecision.BLOCKED,
                        "Blocked by OpenShell: Android device actions and app intents are disabled."
                    )
                } else {
                    PolicyEvaluation(PolicyDecision.ALLOWED, "Android device action permitted.")
                }
            }

            AgentActionType.FILE_WRITE -> {
                val target = step.target.orEmpty()
                if (!isRelativePathWritable(target, policy)) {
                    PolicyEvaluation(
                        PolicyDecision.BLOCKED,
                        "Blocked by OpenShell: \"$target\" is outside jailed writable directories."
                    )
                } else {
                    PolicyEvaluation(PolicyDecision.ALLOWED, "Write permitted inside jailed mount.")
                }
            }

            AgentActionType.SHELL_EXEC -> {
                if (!policy.allowShellExec) {
                    return PolicyEvaluation(
                        PolicyDecision.BLOCKED,
                        "Blocked by OpenShell: Shell execution is disabled."
                    )
                }
                val cmd = step.command.orEmpty().trim()
                if (hasForbiddenShellMetachars(cmd)) {
                    return PolicyEvaluation(
                        PolicyDecision.BLOCKED,
                        "Blocked by OpenShell: Shell chaining, redirection, and subshell operators are forbidden."
                    )
                }
                if (isDestructiveCommand(cmd) && policy.requireApprovalForDestructive) {
                    PolicyEvaluation(
                        PolicyDecision.REQUIRES_APPROVAL,
                        "OpenShell guardrail: Destructive command requires explicit human approval."
                    )
                } else {
                    PolicyEvaluation(PolicyDecision.ALLOWED, "Sandboxed OpenShell command permitted.")
                }
            }
        }
    }

    private fun sandboxRootWithSep(): String {
        val canonical = sandboxRoot.canonicalPath
        return if (canonical.endsWith(File.separator)) canonical else "$canonical${File.separator}"
    }

    private fun resolveConfinedFile(relativePath: String): File? {
        val cleaned = relativePath.trim().removePrefix("/")
        if (cleaned.isEmpty() || cleaned.contains("..") || cleaned.contains('\u0000')) return null
        val target = File(sandboxRoot, cleaned).canonicalFile
        val rootWithSep = sandboxRootWithSep()
        if (target.path != sandboxRoot.canonicalPath && !target.path.startsWith(rootWithSep)) {
            return null
        }
        return target
    }

    fun isRelativePathWritable(relativePath: String, policy: OpenShellPolicy): Boolean {
        val targetFile = resolveConfinedFile(relativePath) ?: return false
        val rootCanonical = sandboxRoot.canonicalFile
        if (targetFile.path == rootCanonical.path) return false
        val relPath = targetFile.relativeTo(rootCanonical).path.replace(File.separatorChar, '/')
        return policy.writableRelativeDirs.any { allowed ->
            val cleanAllowed = allowed.trim().trim('/')
            cleanAllowed.isNotEmpty() && (relPath == cleanAllowed || relPath.startsWith("$cleanAllowed/"))
        }
    }

    fun writeSandboxedFile(relativePath: String, content: String, policy: OpenShellPolicy): Result<File> {
        if (!isRelativePathWritable(relativePath, policy)) {
            return Result.failure(SecurityException("Path \"$relativePath\" blocked by OpenShell policy."))
        }
        val targetFile = resolveConfinedFile(relativePath)
            ?: return Result.failure(SecurityException("Path \"$relativePath\" escaped sandbox root."))
        targetFile.parentFile?.mkdirs()
        targetFile.writeText(content)
        return Result.success(targetFile)
    }

    fun listSandboxedFiles(): List<File> {
        val rootWithSep = sandboxRootWithSep()
        return sandboxRoot.walkTopDown()
            .filter { it.isFile && it.canonicalPath.startsWith(rootWithSep) }
            .sortedByDescending { it.lastModified() }
            .toList()
    }

    /**
     * Executes allowlisted sandbox commands directly in Kotlin with strict canonical
     * path confinement inside [sandboxRoot], avoiding `/system/bin/sh -c` command injection.
     */
    suspend fun runSandboxedShell(command: String, policy: OpenShellPolicy): ShellExecResult =
        withContext(Dispatchers.IO) {
            if (!policy.allowShellExec) {
                return@withContext ShellExecResult(
                    exitCode = 126,
                    output = "openshell: blocked — Shell execution disabled by policy."
                )
            }
            val trimmed = command.trim()
            if (trimmed.isEmpty()) {
                return@withContext ShellExecResult(0, "")
            }
            if (hasForbiddenShellMetachars(trimmed)) {
                return@withContext ShellExecResult(
                    exitCode = 126,
                    output = "openshell: blocked — Shell chaining, subshells, and redirections are disallowed."
                )
            }
            if (policy.networkMode == NetworkPolicyMode.AIR_GAPPED &&
                Regex("\\b(curl|wget|nc|ping|ssh)\\b", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)
            ) {
                return@withContext ShellExecResult(
                    exitCode = 126,
                    output = "openshell: blocked — Network command forbidden in Air-Gapped mode."
                )
            }

            val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
            val cmd = tokens.firstOrNull()?.lowercase() ?: return@withContext ShellExecResult(0, "")
            val args = tokens.drop(1).filter { !it.startsWith("-") }

            when (cmd) {
                "help" -> ShellExecResult(
                    0,
                    "OpenShell Safe Commands: ls [dir], cat <file>, pwd, mkdir <dir>, touch <file>, rm <file>, echo <text>, uname"
                )

                "pwd" -> ShellExecResult(0, sandboxRoot.canonicalPath)

                "uname" -> ShellExecResult(0, "Linux android-openshell aarch64 (NOCA Confined Sandbox)")

                "echo" -> ShellExecResult(0, tokens.drop(1).joinToString(" "))

                "ls" -> {
                    val targets = if (args.isEmpty()) listOf(".") else args
                    val lines = mutableListOf<String>()
                    for (t in targets) {
                        val dir = if (t == ".") sandboxRoot.canonicalFile else resolveConfinedFile(t)
                        if (dir == null) {
                            return@withContext ShellExecResult(1, "ls: blocked path outside sandbox: $t")
                        }
                        if (!dir.exists()) {
                            lines.add("ls: $t: No such file or directory")
                        } else if (dir.isFile) {
                            lines.add("${dir.length()} B  ${dir.relativeTo(sandboxRoot.canonicalFile).path}")
                        } else {
                            val children = dir.listFiles()?.sortedBy { it.name }.orEmpty()
                            if (children.isEmpty()) {
                                lines.add("$t: (empty)")
                            } else {
                                children.forEach { child ->
                                    val rel = child.relativeTo(sandboxRoot.canonicalFile).path
                                    val tag = if (child.isDirectory) "[DIR]" else "${child.length()} B"
                                    lines.add("$tag  $rel")
                                }
                            }
                        }
                    }
                    ShellExecResult(0, lines.joinToString("\n").ifEmpty { "(empty)" })
                }

                "cat" -> {
                    val targetArg = args.firstOrNull()
                        ?: return@withContext ShellExecResult(1, "usage: cat <relative-path>")
                    val file = resolveConfinedFile(targetArg)
                        ?: return@withContext ShellExecResult(126, "cat: blocked path outside sandbox: $targetArg")
                    if (!file.exists() || !file.isFile) {
                        return@withContext ShellExecResult(1, "cat: $targetArg: No such file")
                    }
                    val bytes = file.length()
                    if (bytes > 256 * 1024) {
                        return@withContext ShellExecResult(1, "cat: file exceeds 256 KB preview limit")
                    }
                    ShellExecResult(0, file.readText().ifEmpty { "(empty file)" })
                }

                "mkdir" -> {
                    val targetArg = args.firstOrNull()
                        ?: return@withContext ShellExecResult(1, "usage: mkdir <relative-dir>")
                    if (!isRelativePathWritable(targetArg, policy)) {
                        return@withContext ShellExecResult(126, "mkdir: blocked outside writable mounts: $targetArg")
                    }
                    val dir = resolveConfinedFile(targetArg)
                        ?: return@withContext ShellExecResult(126, "mkdir: blocked path outside sandbox: $targetArg")
                    dir.mkdirs()
                    ShellExecResult(0, "created directory $targetArg")
                }

                "touch" -> {
                    val targetArg = args.firstOrNull()
                        ?: return@withContext ShellExecResult(1, "usage: touch <relative-path>")
                    if (!isRelativePathWritable(targetArg, policy)) {
                        return@withContext ShellExecResult(126, "touch: blocked outside writable mounts: $targetArg")
                    }
                    val file = resolveConfinedFile(targetArg)
                        ?: return@withContext ShellExecResult(126, "touch: blocked path outside sandbox: $targetArg")
                    file.parentFile?.mkdirs()
                    if (!file.exists()) file.createNewFile()
                    ShellExecResult(0, "touched $targetArg")
                }

                "rm" -> {
                    val targetArg = args.firstOrNull()
                        ?: return@withContext ShellExecResult(1, "usage: rm <relative-path>")
                    if (!isRelativePathWritable(targetArg, policy)) {
                        return@withContext ShellExecResult(126, "rm: blocked outside writable mounts: $targetArg")
                    }
                    val file = resolveConfinedFile(targetArg)
                        ?: return@withContext ShellExecResult(126, "rm: blocked path outside sandbox: $targetArg")
                    if (!file.exists()) {
                        return@withContext ShellExecResult(1, "rm: $targetArg: No such file")
                    }
                    if (file.isDirectory) {
                        return@withContext ShellExecResult(126, "rm: recursive directory deletion is disabled in OpenShell")
                    }
                    file.delete()
                    ShellExecResult(0, "removed $targetArg")
                }

                else -> ShellExecResult(
                    126,
                    "openshell: command \"$cmd\" is not in the confined OpenShell allowlist (type \"help\")."
                )
            }
        }

    companion object {
        private val DESTRUCTIVE_REGEX =
            Regex("\\b(rm|rmdir|dd|mkfs|reboot|wipe|kill|chmod\\s+777)\\b", RegexOption.IGNORE_CASE)

        private val FORBIDDEN_SHELL_META = Regex("[;|&`<>\\n\\r]|\\$\\(|\\\\")

        fun hasForbiddenShellMetachars(command: String): Boolean =
            FORBIDDEN_SHELL_META.containsMatchIn(command)

        fun isDestructiveCommand(command: String): Boolean = DESTRUCTIVE_REGEX.containsMatchIn(command)
    }
}
