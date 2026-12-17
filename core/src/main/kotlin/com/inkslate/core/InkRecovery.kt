package com.inkslate.core

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Shared recovery rules for the editable payload, journal snapshots and older companions. */
object InkRecovery {
    /** Repair each source independently. After merging, a deletion from another device must win. */
    fun merge(vararg sources: InkDocument?): InkDocument? {
        var result: InkDocument? = null
        for (source in sources) {
            val clean = source?.withoutSelfContradiction() ?: continue
            result = result?.mergeWith(clean) ?: clean
        }
        return result
    }

    /** A conflict for "HW.pdf" cannot belong to "HW.pdf.backup" or vice versa. */
    fun conflicts(sidecar: File): List<File> {
        val prefix = sidecar.nameWithoutExtension + ".sync-conflict-"
        return sidecar.parentFile?.listFiles { file ->
            file.isFile && file.name.startsWith(prefix) && file.extension == InkDocument.EXTENSION
        }?.sortedBy { it.name }.orEmpty()
    }

    /** Only readable conflicts for this document are candidates for retirement. */
    fun fold(base: InkDocument?, files: List<File>, read: (File) -> InkDocument?): Pair<InkDocument?, List<File>> {
        var merged = base
        val accepted = mutableListOf<File>()
        for (file in files) {
            val other = read(file)?.withoutSelfContradiction() ?: continue
            if (merged != null && other.docId != merged.docId) continue
            merged = merged?.mergeWith(other) ?: other
            accepted += file
        }
        return merged to accepted
    }

    /** Stage alongside the target. Failure must leave the previous working copy in place. */
    fun write(target: File, document: InkDocument): Int {
        val data = document.compacted().serialize().toByteArray()
        val staged = File.createTempFile(".ink-", ".tmp", target.absoluteFile.parentFile)
        try {
            FileOutputStream(staged).use {
                it.write(data)
                it.fd.sync()
            }
            Files.move(staged.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return data.size
        } finally {
            staged.delete()
        }
    }
}
