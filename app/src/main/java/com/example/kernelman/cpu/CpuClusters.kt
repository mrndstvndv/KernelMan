package com.example.kernelman.cpu

/** Readable names for CPU clusters, which the kernel only knows as `policy0`, `policy3`, … */
object CpuClusters {
  const val LITTLE = "LITTLE"
  const val BIG = "BIG"
  const val PRIME = "Prime"

  /** Policies in core order. On every big.LITTLE layout that is also slowest to fastest. */
  fun sort(policyNames: Collection<String>): List<String> =
    policyNames.distinct().sortedWith(compareBy({ it.removePrefix("policy").toIntOrNull() ?: Int.MAX_VALUE }, { it }))

  /** Maps each policy to LITTLE, BIG or Prime; several middle clusters are numbered. */
  fun labels(policyNames: Collection<String>): Map<String, String> {
    val sorted = sort(policyNames)
    return sorted
      .mapIndexed { index, name ->
        name to
          when {
            sorted.size == 1 -> "CPU"
            index == 0 -> LITTLE
            sorted.size == 2 || (index < sorted.lastIndex && sorted.size == 3) -> BIG
            index == sorted.lastIndex -> PRIME
            else -> "$BIG $index"
          }
      }.toMap()
  }
}
