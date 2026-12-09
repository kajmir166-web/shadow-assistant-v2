package com.shadow.assistant.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shadow.assistant.memory.MemoryItem
import com.shadow.assistant.memory.MemoryStore

/** Review, add, edit and delete everything SHADOW remembers about you. Data never leaves the device except in prompts. */
@Composable
fun MemoryDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { MemoryStore(ctx) }
    val items = remember { mutableStateListOf<MemoryItem>().apply { addAll(store.all()) } }
    var editing by remember { mutableStateOf<MemoryItem?>(null) }
    var editText by remember { mutableStateOf("") }
    var newText by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }

    fun reload() { items.clear(); items.addAll(store.all()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Memory (${items.size}/${MemoryStore.MAX_ITEMS})") },
        text = {
            Column {
                Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                    if (items.isEmpty()) Text("কিছু মনে রাখা নেই। বলুন: “মনে রাখো আমার জন্মদিন ১২ মে”।", fontSize = 12.sp)
                    items.forEach { m ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(m.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            Text("✎", fontSize = 18.sp, modifier = Modifier.clickable { editing = m; editText = m.text }.padding(8.dp))
                            Text("🗑", fontSize = 18.sp, modifier = Modifier.clickable { store.delete(m.id); reload() }.padding(8.dp))
                        }
                    }
                }
                OutlinedTextField(
                    value = newText, onValueChange = { newText = it },
                    label = { Text("নতুন তথ্য যোগ করুন") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { if (store.add(newText) != null) { newText = ""; reload() } }) { Text("Add") }
                    TextButton(onClick = { confirmClear = true }, enabled = items.isNotEmpty()) { Text("Clear all") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )

    editing?.let { m ->
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Edit memory") },
            text = { OutlinedTextField(value = editText, onValueChange = { editText = it }, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(onClick = { store.update(m.id, editText); editing = null; reload() }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } }
        )
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("সব মেমোরি মুছবেন?") },
            text = { Text("এটা ফেরানো যাবে না।") },
            confirmButton = { TextButton(onClick = { store.clear(); reload(); confirmClear = false }) { Text("মুছুন") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("না") } }
        )
    }
}
