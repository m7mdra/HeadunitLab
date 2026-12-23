package com.headunitlab.engine

import com.headunitlab.model.HeadunitProfile
import java.util.UUID

/** Adds imported profiles to existing ones without ever changing an existing profile. */
object ProfileImport {
    /** [profiles] is the new full list; [added] are the profiles that came from the import. */
    data class Result(val profiles: List<HeadunitProfile>, val added: List<HeadunitProfile>)

    fun merge(existing: List<HeadunitProfile>, imported: List<HeadunitProfile>, newId: () -> String = { UUID.randomUUID().toString() }): Result {
        val all = existing.toMutableList()
        val added = mutableListOf<HeadunitProfile>()
        for (p in imported) {
            // Every config has a Default profile; an untouched one carries nothing worth importing.
            if (p == HeadunitProfile.default()) continue
            val clash = all.firstOrNull { it.id == p.id }
            val new = if (clash == null) p else p.copy(id = newId(), name = if (clash.name == p.name) "${p.name} (imported)" else p.name)
            // Already here, from this file or an earlier import of it.
            if (clash == p || all.any { it.copy(id = new.id) == new }) continue
            all += new
            added += new
        }
        return Result(all, added)
    }
}
