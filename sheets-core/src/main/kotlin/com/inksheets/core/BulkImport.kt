package com.inksheets.core

import java.io.File
import java.util.zip.ZipFile

/**
 * Bringing in a whole download of band music at once - a class website's "download all", a
 * director's shared folder, a zip of a semester's concerts - with as little sorting left over as
 * possible.
 *
 * Parts are gathered into songs by [ImportPlan] (file names, the words printed on the page, and a
 * scan read where there are no words). Folders become setlists: a folder of songs is a concert,
 * and a folder of parts named only for their instrument ("Trombone 2.pdf") is one song, whose own
 * folder is then the concert. Songs keep the order their track numbers give them.
 *
 * The files are copied into the music folder under the download's own name, keeping its folders,
 * so importing the same download again later finds everything already there and adds only what is
 * new - an updated part replaces nothing, and nothing arrives twice.
 */
object BulkImport {

    val MUSIC = setOf("pdf", "png", "jpg", "jpeg", "webp")
    val SOUND = setOf("mp3", "wav", "m4a", "aac", "ogg", "flac", "aif", "aiff")

    data class Song(
        val title: String,
        /** Parts, with [ImportPlan.PlannedPart.file] relative to the download's root. */
        val parts: List<ImportPlan.PlannedPart>,
        val audio: List<String>,
        /** A song already in the library to add these to, instead of making one. */
        val into: String? = null,
        /** Kept apart from any other song of the same name (split by the person). */
        val apart: Boolean = false,
        /** What setlists call it; its title unless the person made two of one name. */
        val key: String = title
    )

    data class SetlistPlan(val name: String, val songTitles: List<String>)

    data class Plan(val name: String, val songs: List<Song>, val setlists: List<SetlistPlan>)

    /**
     * Plan an import of [files] (paths relative to the download's root, forward slashes), which is
     * called [rootName]. [textOf] and [recognise] read a file's printed words, as for [ImportPlan].
     */
    fun plan(
        rootName: String,
        files: List<String>,
        textOf: (String) -> String? = { null },
        recognise: (String) -> String? = { null },
        onProgress: (done: Int, of: Int) -> Unit = { _, _ -> }
    ): Plan {
        val usable = files.filter { f ->
            val segments = f.split('/')
            segments.none { it.startsWith(".") || it == "__MACOSX" }
        }
        val music = usable.filter { ext(it) in MUSIC }.sortedWith(compareBy({ trackNumber(it) }, { it.lowercase() }))
        val sound = usable.filter { ext(it) in SOUND }

        data class Placed(val part: ImportPlan.PlannedPart, val title: String, val concert: String, val order: Int)
        val songFolders = music.groupBy { it.substringBeforeLast('/', "") }.mapValues { (_, f) -> ImportPlan.folderIsSong(f) }
        val placed = music.mapIndexed { i, file ->
            onProgress(i, music.size)
            val part = ImportPlan.readPart(file, textOf, recognise)
            Placed(part, ImportPlan.songTitle(file, songFolders[file.substringBeforeLast('/', "")] == true), concertOf(file), trackNumber(file))
        }
        onProgress(music.size, music.size)

        // Songs: one per title, wherever in the download its parts are.
        val byKey = LinkedHashMap<String, MutableList<Placed>>()
        placed.forEach { byKey.getOrPut(Library.titleKey(it.title)) { ArrayList() } += it }
        // A recording goes with the song whose title its name starts with - "Sleigh Ride demo.mp3"
        // - the longest such title, so "Sleigh Ride Jazz" does not go to "Sleigh Ride".
        val audioFor = sound.groupBy { a ->
            val key = Library.titleKey(ImportPlan.songTitle(a))
            byKey.keys.filter { key == it || key.startsWith("$it ") }.maxByOrNull { it.length }
        }
        val songs = byKey.map { (key, group) ->
            Song(bestTitle(group.map { it.title }), group.map { it.part }, audioFor[key].orEmpty())
        }
        val titleOf = songs.associateBy({ Library.titleKey(it.title) }, { it.title })

        // A folder holding one song's parts - "Music/24K Magic/24K Magic - Trumpet 1.pdf" - is that
        // song's folder, not a concert: its parent is. Worked out from the titles, since a song's
        // files are often named for the song as well as the part.
        val oneSong = placed.groupBy { it.part.file.substringBeforeLast('/', "") }
            .filterValues { members -> members.map { Library.titleKey(it.title) }.distinct().size == 1 }.keys
        fun concertFor(p: Placed): String {
            val dir = p.part.file.substringBeforeLast('/', "")
            return if (dir in oneSong && dir.isNotEmpty()) dir.substringBeforeLast('/', "") else p.concert
        }

        // Setlists: one per concert folder, songs in track order and each once.
        val concerts = LinkedHashMap<String, MutableList<Placed>>()
        placed.forEach { concerts.getOrPut(concertFor(it)) { ArrayList() } += it }
        val setlists = concerts.map { (concert, members) ->
            val ordered = members.sortedWith(compareBy({ it.order }, { Library.sortKey(it.title) }))
                .map { titleOf.getValue(Library.titleKey(it.title)) }
                .distinct()
            // A folder called something like "Music" says nothing: the download's own name does.
            val folder = concert.substringAfterLast('/')
            SetlistPlan(if (concert.isEmpty() || ImportPlan.isGenericFolder(folder)) rootName else ImportPlan.cleanFolderName(folder), ordered)
        }.filter { it.songTitles.isNotEmpty() }
            // Two folders that both come out as the download's name are one setlist.
            .groupBy { Library.matchKey(it.name) }.map { (_, same) -> SetlistPlan(same.first().name, same.flatMap { it.songTitles }.distinct()) }
        return Plan(rootName, songs, setlists)
    }

    /** The folder a file's concert is: its own folder, or its song folder's parent for a part named only by instrument. */
    fun concertOf(file: String): String {
        val dir = file.substringBeforeLast('/', "")
        return if (ImportPlan.onlyPartName(file.substringAfterLast('/'))) dir.substringBeforeLast('/', "") else dir
    }

    /** The number a file or its song folder is filed under ("03 - Sleigh Ride"), for ordering. */
    fun trackNumber(file: String): Int {
        val name = file.substringAfterLast('/')
        val own = if (ImportPlan.onlyPartName(name)) file.substringBeforeLast('/', "").substringAfterLast('/') else name
        // "03 - Sleigh Ride", "3. Sleigh Ride", "03 Sleigh Ride" - but not "76 Trombones".
        val m = Regex("""^\s*(\d{1,3})\s*[-–—.)_]""").find(own) ?: Regex("""^\s*(0\d{1,2})\s""").find(own)
        return m?.groupValues?.get(1)?.toIntOrNull() ?: Int.MAX_VALUE
    }

    /** Of the ways a song's title was written, the one with the most capitals and spaces kept. */
    private fun bestTitle(titles: List<String>): String =
        titles.groupingBy { it }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenByDescending { e -> e.key.count { it == ' ' } }.thenByDescending { e -> e.key.count { it.isUpperCase() } })
            .first().key

    private fun ext(path: String) = path.substringAfterLast('.', "").lowercase()

    // ---- reading a download ----------------------------------------------------------

    /** A download to import: a folder, or a zip. [list] gives paths relative to its root. */
    interface Source {
        val name: String
        fun list(): List<String>
        /** Copy [path] to [to]. */
        fun copy(path: String, to: File)
        /** The file itself, where it already is one (a folder's); null inside a zip. */
        fun fileOf(path: String): File?
    }

    class FolderSource(private val folder: File) : Source {
        override val name: String = folder.name
        override fun list(): List<String> = folder.walkTopDown()
            .onEnter { it == folder || !it.name.startsWith(".") }
            .filter { it.isFile }
            .map { it.relativeTo(folder).invariantSeparatorsPath }
            .toList()
        override fun copy(path: String, to: File) {
            to.parentFile?.mkdirs()
            File(folder, path).copyTo(to, overwrite = true)
        }
        override fun fileOf(path: String): File = File(folder, path)
    }

    class ZipSource(private val zip: File) : Source {
        override val name: String = ImportPlan.cleanFolderName(zip.nameWithoutExtension)
        /**
         * Names as they can be on every system, to the names in the zip. A zip made on a Mac can
         * hold names Windows refuses - a folder called "*Student Arrangements" - and one of those
         * used to stop the whole import.
         */
        private val entries: Map<String, String> by lazy {
            ZipFile(zip).use { z ->
                val out = LinkedHashMap<String, String>()
                z.entries().toList().filter { !it.isDirectory }.forEach { e ->
                    val raw = e.name.replace('\\', '/')
                    if (!safe(raw)) return@forEach
                    val clean = portablePath(raw)
                    var named = clean
                    var n = 2
                    while (named in out) named = clean.substringBeforeLast('.') + " (" + n++ + ")." + clean.substringAfterLast('.')
                    out[named] = e.name
                }
                out
            }
        }
        override fun list(): List<String> = entries.keys.toList()
        override fun copy(path: String, to: File) {
            val original = entries[path] ?: return
            ZipFile(zip).use { z ->
                val entry = z.getEntry(original) ?: return
                to.parentFile?.mkdirs()
                z.getInputStream(entry).use { input -> to.outputStream().use { input.copyTo(it) } }
            }
        }
        override fun fileOf(path: String): File? = null
        /** Never a path that climbs out of where it is put. */
        private fun safe(path: String) = path.split('/').none { it == ".." } && !path.startsWith("/")
    }

    /**
     * [path] with each folder and file name made one every system accepts: none of \ : * ? " < > |
     * or control characters, no trailing dots or spaces, and none of Windows' reserved names.
     */
    fun portablePath(path: String): String = path.split('/').filter { it.isNotEmpty() }.joinToString("/") { part ->
        val cleaned = part.filter { it >= ' ' && it !in "\\:*?\"<>|" }.trim().trimEnd('.', ' ').ifEmpty { "_" }
        if (cleaned.substringBefore('.').uppercase() in RESERVED) "_$cleaned" else cleaned
    }

    private val RESERVED = setOf("CON", "PRN", "AUX", "NUL") + (1..9).flatMap { listOf("COM$it", "LPT$it") }

    /** What to do with a file that differs from the copy already in the library - one with marks, or a new edition. */
    enum class Changed { KEEP_MINE, KEEP_BOTH, REPLACE }

    /** The files of [plan] already in the library under the same name, but not the same: library paths. */
    fun changed(plan: Plan, source: Source, root: File, inPlace: String? = null): List<String> {
        if (inPlace != null) return emptyList()
        val base = uniqueBase(root, plan.name)
        return plan.songs.flatMap { s -> s.parts.map { it.file } + s.audio }.distinct().filter { path ->
            val target = File(root, "$base/$path")
            target.isFile && target.length() > 0L && !sameAs(source, path, target)
        }.map { "$base/$it" }
    }

    private fun sameAs(source: Source, path: String, target: File): Boolean {
        source.fileOf(path)?.let { f -> return f.length() == target.length() && f.readBytes().contentEquals(target.readBytes()) }
        val copy = File.createTempFile("incoming", null)
        return try {
            source.copy(path, copy)
            copy.length() == target.length() && copy.readBytes().contentEquals(target.readBytes())
        } finally { copy.delete() }
    }

    /**
     * The song in [library] that [title] clearly is: the one holding [files] already (this
     * download, brought in before), else the only one of that title. Null when there is none, and
     * when there is more than one - two arrangements of a piece are told apart by a person.
     */
    fun existing(library: Library, title: String, files: List<String> = emptyList()): com.inksheets.core.Song? {
        val wanted = files.toSet()
        library.songs.firstOrNull { s -> s.all.any { it.file in wanted } }?.let { return it }
        return library.songs.filter { Library.matchKey(it.title) == Library.matchKey(title) }.singleOrNull()?.takeIf { !it.apart }
    }

    /** Where [plan]'s [file] is kept in the library. */
    fun placeOf(plan: String, file: String): String = uniqueBase(File("."), plan) + "/" + file

    /**
     * Put [plan] into [library]: files copied under `<root>/<plan name>/` (unless [inPlace], for a
     * folder already inside the music folder, given as its library-relative path), songs added or
     * gained parts, and - with [makeSetlists] - the setlists, in a folder of their own when there
     * are several. [skip] holds song titles left out.
     */
    fun apply(
        plan: Plan,
        source: Source,
        library: Library,
        root: File,
        makeSetlists: Boolean,
        skip: Set<String> = emptySet(),
        inPlace: String? = null,
        /** For files that differ from the copy here: the marked copy stays unless the person said otherwise. */
        onChanged: Changed = Changed.KEEP_MINE
    ): Result {
        val base = inPlace ?: uniqueBase(root, plan.name)
        val extra = HashMap<String, String>()
        fun placed(path: String): String {
            val rel = if (base.isEmpty()) path else "$base/$path"
            if (inPlace == null) {
                val target = File(root, rel)
                if (!target.isFile || target.length() == 0L) source.copy(path, target)
                else {
                    // Brought in before: the same file changes nothing. A different one is a new
                    // edition, or this copy has marks in it now, and only the person can say
                    // which should stay: see [Changed].
                    val incoming = File(target.parentFile, ".${target.name}.incoming")
                    source.copy(path, incoming)
                    val same = incoming.length() == target.length() && incoming.readBytes().contentEquals(target.readBytes())
                    if (same || onChanged == Changed.KEEP_MINE) incoming.delete()
                    else if (onChanged == Changed.KEEP_BOTH) {
                        // Named for what is in it, so the same edition again is found, not added again.
                        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(incoming.readBytes())
                            .take(4).joinToString("") { "%02x".format(it.toInt() and 255) }
                        val other = File(target.parentFile, "${target.nameWithoutExtension} (new $hash).${target.extension}")
                        if (other.isFile) incoming.delete()
                        else if (!incoming.renameTo(other)) { incoming.copyTo(other, overwrite = true); incoming.delete() }
                        extra[rel] = rel.substringBeforeLast('/') + "/" + other.name
                    } else {
                        LibraryTrash(root, library).keepFile(rel, "${target.nameWithoutExtension} (replaced by a new download)")
                        if (!incoming.renameTo(target)) { incoming.copyTo(target, overwrite = true); incoming.delete() }
                    }
                }
            }
            return rel
        }
        var added = 0
        var matched = 0
        val ids = HashMap<String, String>()
        for (song in plan.songs) {
            if (song.title in skip) continue
            // Each file's part has the id the folder scan would give it, so the two agree.
            val parts = song.parts.flatMap { planned ->
                val rel = placed(planned.file)
                listOfNotNull(rel, extra[rel]).map { planned.copy(file = it).toPart().copy(id = Library.partIdFor(it)) }
            }
            val audio = song.audio.flatMap { val rel = placed(it); listOfNotNull(rel, extra[rel]) }.map { AudioTrack(file = it) }
            val existing = song.into?.let { library.song(it) }
                ?: if (song.apart) null else existing(library, song.title, (parts.map { it.file } + audio.map { it.file }))
            val target = if (existing != null) {
                matched++
                existing
            } else {
                added++
                // Beside others of its name, it is kept apart: they are joined only by a person.
                val alone = library.songs.none { Library.matchKey(it.title) == Library.matchKey(song.title) }
                if (song.apart || !alone) library.addSong(song.title, emptyList()) { apart = true } else library.ensureSong(song.title)
            }
            parts.forEach { library.writePart(target.id, it) }
            val have = library.song(target.id)?.audio.orEmpty()
            val newAudio = audio.filter { a -> have.none { it.file == a.file } }
            if (newAudio.isNotEmpty()) library.editSong(target.id) { this.audio = have + newAudio }
            ids[song.key] = target.id
        }
        var setlists = 0
        if (makeSetlists) {
            val wanted = plan.setlists.map { s -> s.name to s.songTitles.mapNotNull(ids::get).distinct() }.filter { it.second.isNotEmpty() }
            val folder = if (wanted.size > 1) {
                library.foldersIn(null).firstOrNull { it.name == plan.name } ?: library.addFolder(plan.name)
            } else null
            for ((name, songIds) in wanted) {
                // Importing the same download again brings a setlist up to date rather than making a second.
                val setlist = library.setlistsIn(folder?.id).firstOrNull { Library.matchKey(it.name) == Library.matchKey(name) }
                    ?: library.addSetlist(name, folder?.id).also { setlists++ }
                val have = setlist.entries.map { it.songId }.toSet()
                val more = songIds.filter { it !in have }.map { SetlistEntry(songId = it) }
                if (more.isNotEmpty()) library.editSetlist(setlist.id) { entries = setlist.entries + more }
            }
        }
        return Result(added, matched, setlists, ids.values.distinct())
    }

    data class Result(val songsAdded: Int, val songsMatched: Int, val setlistsMade: Int, val songIds: List<String> = emptyList())

    /** Where a download goes: its own name, the same folder again when re-importing it. */
    private fun uniqueBase(root: File, name: String): String {
        val safe = name.map { if (it in "\\/:*?\"<>|") ' ' else it }.joinToString("").trim().ifEmpty { "Imported" }
        return "Imported/$safe"
    }
}
