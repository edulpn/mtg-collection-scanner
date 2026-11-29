package dev.edulpn.cardscanner.domain.collection

/** Card condition, best first. New copies default to [NM] (spec §6.1). */
enum class Condition { NM, LP, MP, HP, DMG }

/** Marks set under "More options" (spec §5.8). */
enum class CopyFlag { SIGNED, ALTERED, MISPRINT, PROXY }
