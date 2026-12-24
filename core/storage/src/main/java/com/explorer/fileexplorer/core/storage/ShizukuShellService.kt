package com.explorer.fileexplorer.core.storage

/**
 * Small Shizuku UserService used by the file repository. It intentionally exposes one
 * bounded command surface to the app process; all path validation and command construction
 * stays in [ShizukuFileRepository].
 *
 * The Shizuku server instantiates this class by name in its own process, so R8 must keep its
 * no-arg constructor (see consumer-rules.pro).
 */
class ShizukuShellService : IShizukuShellService.Stub() {
    override fun execute(command: String, timeoutMs: Long): String {
        require(command.length <= MAX_COMMAND_LENGTH) { "Shizuku command is too long" }
        val process = ProcessBuilder("sh", "-c", command)
            .redirectErrorStream(true)
            .start()
        return ShellProcessRunner.run(process, timeoutMs)
    }

    companion object {
        private const val MAX_COMMAND_LENGTH = 16 * 1024
        const val TIMEOUT_EXIT_CODE = ShellProcessRunner.TIMEOUT_EXIT_CODE
    }
}
