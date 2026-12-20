package com.inksheets.ui

import androidx.compose.runtime.*
import java.util.UUID

/** All stored page numbers are one-based PDF pages. Only editor callbacks are zero-based. */
internal data class Landmark(val name:String, val page:Int, val bar:Int? = null)

internal class Rehearsal(private val platform:SheetsPlatform, owner:String) {
    private val key = "rehearsal_" + UUID.nameUUIDFromBytes(owner.toByteArray())
    private var splits by mutableStateOf(platform.pref(key+"_splits").orEmpty().split(',').mapNotNull { pair ->
        val page=pair.substringBefore(':').toIntOrNull() ?: return@mapNotNull null
        val value=pair.substringAfter(':').toIntOrNull()?.takeIf { it in 20..80 } ?: return@mapNotNull null
        page to value
    }.toMap())
    fun split(page:Int)=splits[page]
    fun setSplit(page:Int,percent:Int?) {
        require(page>0 && (percent==null || percent in 20..80))
        val next=if(percent==null) splits-page else splits+(page to percent)
        platform.setPref(key+"_splits",next.entries.joinToString(",") { "${it.key}:${it.value}" })
        splits=next
    }
    var marks by mutableStateOf(platform.pref(key).orEmpty().lines().mapNotNull {
        val fields = it.split('|')
        val page = fields.getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null
        Landmark(fields.first(),page,fields.getOrNull(2)?.toIntOrNull())
    })
        private set
    var order by mutableStateOf(platform.pref(key+"_order").orEmpty())
        private set
    var recent by mutableStateOf(emptyList<Int>())
        private set
    var sequence by mutableStateOf(emptyList<Int>())
        private set
    var index by mutableStateOf(0)
        private set

    fun update(name:String, mark:Landmark?) {
        val next = (marks.filterNot { it.name.equals(name,true) }+listOfNotNull(mark)).sortedBy { it.page }
        platform.setPref(key,next.joinToString("\n") { "${it.name}|${it.page}|${it.bar ?: ""}" })
        marks=next
    }

    fun rememberPage(page:Int) {
        recent=(listOf(page)+recent).distinct().take(6)
    }

    fun start(pages:List<Int>) {
        order=pages.joinToString(", ")
        platform.setPref(key+"_order",order)
        index=0
        sequence=pages
    }
    fun stop() { sequence=emptyList(); index=0 }

    /** A skipped page or an unrelated jump cancels the route. Repeated pages retain their occurrence. */
    fun turn(page:Int, count:Int, step:Int):Int? {
        if(sequence.isEmpty()) return null
        if(sequence[index]!=page+1 || sequence.any { it !in 1..count }) {
            stop()
            return null
        }
        val next=index+step
        if(next !in sequence.indices) return page
        index=next
        return sequence[index]-1
    }
}

internal fun parseOrder(raw:String, range:IntRange):List<Int>? {
    if(raw.length>512) return null
    val pages=raw.trim().split(Regex("[,\\s]+")).map { it.toIntOrNull()?.takeIf(range::contains) ?: return null }
    return pages.takeIf { it.size>=2 && it.zipWithNext().none { (a,b)->a==b } }
}

internal fun barFor(query:String, marks:List<Landmark>):Int? {
    val match=Regex("""(.+?)\s*([+\-−])\s*(\d{1,5})""").matchEntire(query.trim())
    val base=match?.groupValues?.get(1)?.trim() ?: query.trim()
    val n=base.toIntOrNull() ?: marks.firstOrNull { it.name.equals(base,true) }?.bar ?: return null
    val delta=match?.groupValues?.get(3)?.toInt() ?: 0
    return (n.toLong() + if(match?.groupValues?.get(2)=="+") delta else -delta).takeIf { it in 1..99999 }?.toInt()
}
