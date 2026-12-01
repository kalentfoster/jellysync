package com.jellysync.sync

import com.jellysync.api.JellyfinClient
import com.jellysync.api.RemoteItem
import com.jellysync.data.Prefs

/**
 * wanted: everything that should be on the tablet, in download priority order.
 * skippedForSpace: items left out because of the storage cap.
 */
data class Plan(
    val wanted: List<RemoteItem>,
    val skippedForSpace: Int,
    val showCount: Int,
)

object SyncPlanner {

    /** Throws if any server call fails, so a half-built plan never causes deletions. */
    suspend fun build(api: JellyfinClient, userId: String): Plan {
        // Movies: newest unwatched
        val movies = if (Prefs.movieCount > 0) api.latestMovies(userId, Prefs.movieCount) else emptyList()

        // TV: shows in Next Up, then pinned shows
        val rules = Prefs.shows
        val nextUp = if (Prefs.useNextUp) api.nextUp(userId, Prefs.nextUpDays) else emptyList()
        val seriesToNextEpisode = LinkedHashMap<String, String?>()
        for (ep in nextUp) {
            val sid = ep.seriesId ?: continue
            if (!seriesToNextEpisode.containsKey(sid)) seriesToNextEpisode[sid] = ep.id
        }
        for (rule in rules.values) {
            if (rule.pinned && !seriesToNextEpisode.containsKey(rule.seriesId)) {
                seriesToNextEpisode[rule.seriesId] = null
            }
        }

        val perShow = ArrayList<List<RemoteItem>>()
        for ((seriesId, nextEpisodeId) in seriesToNextEpisode) {
            val count = rules[seriesId]?.count ?: Prefs.defaultEpisodes
            if (count <= 0) continue
            val eps = api.episodes(userId, seriesId)
            if (eps.isEmpty()) continue
            val fromNextUp = nextEpisodeId?.let { id -> eps.indexOfFirst { it.id == id } } ?: -1
            val start = if (fromNextUp >= 0) fromNextUp else eps.indexOfLast { it.played } + 1
            perShow.add(eps.drop(start).filter { !it.played }.take(count))
        }

        // Interleave so every show gets its next episode before any show gets a second one.
        val episodes = ArrayList<RemoteItem>()
        var round = 0
        while (true) {
            var any = false
            for (list in perShow) {
                if (round < list.size) {
                    episodes.add(list[round])
                    any = true
                }
            }
            if (!any) break
            round++
        }

        val ordered = episodes + movies
        val capBytes = Prefs.capGb.toLong() * 1024L * 1024L * 1024L
        if (capBytes <= 0L) return Plan(ordered, 0, perShow.size)

        // Apply the storage cap in priority order. Once a show's episode doesn't fit,
        // skip that show's later episodes too, so there are no gaps.
        val wanted = ArrayList<RemoteItem>()
        val blockedShows = HashSet<String>()
        var total = 0L
        var skipped = 0
        for (item in ordered) {
            val show = item.seriesId
            val blocked = show != null && show in blockedShows
            if (!blocked && total + item.sizeBytes <= capBytes) {
                wanted.add(item)
                total += item.sizeBytes
            } else {
                skipped++
                if (show != null) blockedShows.add(show)
            }
        }
        return Plan(wanted, skipped, perShow.size)
    }
}
