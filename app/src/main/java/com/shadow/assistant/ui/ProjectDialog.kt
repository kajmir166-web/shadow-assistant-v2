package com.shadow.assistant.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.webkit.WebView
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.shadow.assistant.codegen.CodeBuilder
import com.shadow.assistant.codegen.CodeProject
import com.shadow.assistant.codegen.ProjectStore
import kotlinx.coroutines.launch

/** View, copy, preview (HTML), save (Downloads ZIP) and share a generated project. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ProjectDialog(project: CodeProject, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf(project.files.first().path) }
    var preview by remember { mutableStateOf(false) }
    val file = project.files.firstOrNull { it.path == selected } ?: project.files.first()
    val htmlPath = project.files.firstOrNull { it.path.endsWith("index.html") }?.path
        ?: project.files.firstOrNull { it.path.endsWith(".html") }?.path

    fun toast(m: String) = Toast.makeText(ctx, m, Toast.LENGTH_LONG).show()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(project.name, fontSize = 18.sp) },
        text = {
            Column {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    project.files.forEach { f ->
                        Text(
                            f.path,
                            fontSize = 12.sp,
                            color = if (f.path == selected && !preview) Color(0xFFFF6B81) else Color.Unspecified,
                            modifier = Modifier.clickable { selected = f.path; preview = false }.padding(6.dp)
                        )
                    }
                }
                if (preview && htmlPath != null) {
                    val html = remember(project) { CodeBuilder.bundleHtml(project, htmlPath) }
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().height(340.dp),
                        factory = { c ->
                            WebView(c).apply {
                                settings.javaScriptEnabled = true
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                            }
                        }
                    )
                } else {
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 340.dp)
                            .background(Color(0x22000000))
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                            .padding(8.dp)
                    ) {
                        Text(file.content, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                    }
                }
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText(file.path, file.content))
                        toast("Copied ${file.path}")
                    }) { Text("Copy", fontSize = 12.sp) }
                    if (htmlPath != null) {
                        OutlinedButton(onClick = { preview = !preview }) {
                            Text(if (preview) "Code" else "Preview", fontSize = 12.sp)
                        }
                    }
                }
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = {
                        scope.launch {
                            try {
                                val where = ProjectStore.exportToDownloads(ctx, project)
                                ProjectStore.saveFolder(ctx, project)
                                toast("Saved: $where")
                            } catch (e: Exception) {
                                toast("Save হয়নি: ${e.message}")
                            }
                        }
                    }) { Text("Save ZIP", fontSize = 12.sp) }
                    OutlinedButton(onClick = {
                        scope.launch {
                            try {
                                ctx.startActivity(ProjectStore.shareZip(ctx, project))
                            } catch (e: Exception) {
                                toast("Share হয়নি: ${e.message}")
                            }
                        }
                    }) { Text("Share", fontSize = 12.sp) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}
