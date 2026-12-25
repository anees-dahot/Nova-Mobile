package com.anees.novamobile.ui.common

import com.anees.novamobile.data.model.Episode
import java.time.LocalDate

/** False only for an announced date still ahead of today (local): nothing to download yet. No date counts as aired. */
fun Episode.aired(today: LocalDate = LocalDate.now()): Boolean =
    airDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.isAfter(today) != true
