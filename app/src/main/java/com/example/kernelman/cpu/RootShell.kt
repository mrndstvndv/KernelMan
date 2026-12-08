package com.example.kernelman.cpu

import android.util.Log
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ShellResult(
  val command: String,
  val exitCode: Int,
  val stdout: String,
  val stderr: String,
)

object RootShell {
  private const val tag = "RootShell"

  init {
    Shell.enableVerboseLogging = false
    Shell.setDefaultBuilder(
      Shell.Builder.create()
        .setFlags(Shell.FLAG_MOUNT_MASTER)
        .setTimeout(10),
    )
  }

  suspend fun run(command: String, logOutput: Boolean = true): ShellResult =
    withContext(Dispatchers.IO) {
      if (logOutput) {
        Log.d(tag, "run() command=$command")
      }

      val shell =
        try {
          Shell.getShell()
        } catch (throwable: Throwable) {
          Log.e(tag, "run() su unavailable", throwable)
          throw CpuException(CpuError.RootUnavailable, throwable)
        }

      if (!shell.isRoot) {
        if (logOutput) {
          Log.e(tag, "run() root shell unavailable (isRoot=false)")
        }
        throw CpuException(CpuError.RootUnavailable)
      }

      val stdout = ArrayList<String>()
      val stderr = ArrayList<String>()
      val result = Shell.cmd(command).to(stdout, stderr).exec()
      val stdoutText = stdout.joinToString("\n").trim()
      val stderrText = stderr.joinToString("\n").trim()

      if (logOutput) {
        Log.d(tag, "run() exitCode=${result.code} stdout=$stdoutText stderr=$stderrText")
      }
      ShellResult(
        command = command,
        exitCode = result.code,
        stdout = stdoutText,
        stderr = stderrText,
      )
    }
}
