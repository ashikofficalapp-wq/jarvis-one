package com.jarvis.assistant.tools
import android.app.Activity
import android.content.Intent
import android.os.Bundle
class LaunchProxyActivity : Activity() {
 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  val pkg = intent.getStringExtra("target_package")
  if (!pkg.isNullOrBlank()) {
   packageManager.getLaunchIntentForPackage(pkg)?.apply {
    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
   }?.let { runCatching { startActivity(it) } }
  }
  finish()
 }
}
