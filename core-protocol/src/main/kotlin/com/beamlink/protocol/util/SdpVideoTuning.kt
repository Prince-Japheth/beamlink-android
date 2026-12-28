package com.beamlink.protocol.util

/**
 * Reorders WebRTC video SDP codecs to prefer hardware H.264 and injects explicit
 * bandwidth hints so local/LAN screen shares start crisp instead of at ~300 kbps.
 */
object SdpVideoTuning {
    private val nonVideoPayloadCodecs = setOf("rtx", "red", "ulpfec", "flexfec-03")

    fun tune(
        sdp: String,
        preferH264: Boolean = true,
        minBitrateKbps: Int = 2500,
        startBitrateKbps: Int = 6000,
        maxBitrateKbps: Int = 14000
    ): String {
        if (sdp.isEmpty()) return sdp
        val normalized = sdp.replace("\r\n", "\n").replace("\r", "\n")
        val hadTrailingNewline = normalized.endsWith("\n")
        val lines = normalized.split("\n").toMutableList()
        if (hadTrailingNewline && lines.lastOrNull() == "") {
            lines.removeAt(lines.lastIndex)
        }

        val videoStart = lines.indexOfFirst { it.startsWith("m=video ") }
        if (videoStart == -1) return sdp
        val videoEndRel = lines.subList(videoStart + 1, lines.size).indexOfFirst { it.startsWith("m=") }
        val videoEnd = if (videoEndRel == -1) lines.size else videoStart + 1 + videoEndRel

        val section = lines.subList(videoStart, videoEnd).toMutableList()

        // 1. Parse payload types from a=rtpmap and a=fmtp apt mappings
        val codecByPt = LinkedHashMap<String, String>()
        val h264Pts = ArrayList<String>()
        val aptByRtxPt = HashMap<String, String>()

        for (line in section) {
            if (line.startsWith("a=rtpmap:")) {
                val body = line.removePrefix("a=rtpmap:")
                val parts = body.split(" ", limit = 2)
                if (parts.size == 2) {
                    val pt = parts[0].trim()
                    val codec = parts[1].substringBefore("/").lowercase()
                    codecByPt[pt] = codec
                    if (codec == "h264") {
                        h264Pts.add(pt)
                    }
                }
            } else if (line.startsWith("a=fmtp:")) {
                val body = line.removePrefix("a=fmtp:")
                val parts = body.split(" ", limit = 2)
                if (parts.size == 2) {
                    val pt = parts[0].trim()
                    val apt = extractParam("apt", parts[1])
                    if (apt != null) {
                        aptByRtxPt[pt] = apt
                    }
                }
            }
        }

        // 2. Reorder m=video payload types to prefer H.264 (+ paired RTX PTs)
        if (preferH264 && h264Pts.isNotEmpty()) {
            val mParts = section[0].split(" ").filter { it.isNotEmpty() }
            if (mParts.size > 3) {
                val header = mParts.subList(0, 3)
                val allPts = mParts.subList(3, mParts.size)
                val h264Set = h264Pts.toSet()

                val preferred = ArrayList<String>()
                val preferredSet = HashSet<String>()
                for (hpt in h264Pts) {
                    if (allPts.contains(hpt) && preferredSet.add(hpt)) {
                        preferred.add(hpt)
                    }
                    for ((rtxPt, apt) in aptByRtxPt) {
                        if (apt == hpt && allPts.contains(rtxPt) && preferredSet.add(rtxPt)) {
                            preferred.add(rtxPt)
                        }
                    }
                }
                for (pt in allPts) {
                    if (h264Set.contains(aptByRtxPt[pt]) && preferredSet.add(pt)) {
                        preferred.add(pt)
                    }
                }
                val rest = allPts.filter { !preferredSet.contains(it) }
                section[0] = (header + preferred + rest).joinToString(" ")
            }
        }

        // 3. Remove existing b=AS: / b=TIAS: lines inside video section and insert b=AS:<max>
        section.removeAll { it.startsWith("b=AS:") || it.startsWith("b=TIAS:") }
        val cIndex = section.indexOfFirst { it.startsWith("c=") }
        val insertAt = if (cIndex >= 0) cIndex + 1 else 1
        section.add(insertAt.coerceAtMost(section.size), "b=AS:$maxBitrateKbps")

        // 4. Inject/update x-google-*-bitrate on video codec a=fmtp lines
        val bitrateParams =
            "x-google-min-bitrate=$minBitrateKbps;x-google-start-bitrate=$startBitrateKbps;x-google-max-bitrate=$maxBitrateKbps"
        val targetPts = codecByPt.filterValues { it !in nonVideoPayloadCodecs }.keys
        val fmtpHandled = HashSet<String>()

        for (i in section.indices) {
            val line = section[i]
            if (!line.startsWith("a=fmtp:")) continue
            val body = line.removePrefix("a=fmtp:")
            val parts = body.split(" ", limit = 2)
            if (parts.size != 2) continue
            val pt = parts[0].trim()
            if (pt !in targetPts) continue
            val cleaned = stripGoogleBitrateParams(parts[1])
            section[i] = if (cleaned.isEmpty()) {
                "a=fmtp:$pt $bitrateParams"
            } else {
                "a=fmtp:$pt $cleaned;$bitrateParams"
            }
            fmtpHandled.add(pt)
        }

        val missingPts = targetPts.filter { it !in fmtpHandled }.toSet()
        if (missingPts.isNotEmpty()) {
            var i = section.lastIndex
            while (i >= 0) {
                val line = section[i]
                if (line.startsWith("a=rtpmap:")) {
                    val pt = line.removePrefix("a=rtpmap:").substringBefore(" ").trim()
                    if (pt in missingPts) {
                        section.add(i + 1, "a=fmtp:$pt $bitrateParams")
                    }
                }
                i--
            }
        }

        val out = ArrayList<String>(lines.size + section.size)
        out.addAll(lines.subList(0, videoStart))
        out.addAll(section)
        out.addAll(lines.subList(videoEnd, lines.size))
        val result = out.joinToString("\r\n")
        return if (hadTrailingNewline) "$result\r\n" else result
    }

    private fun extractParam(name: String, params: String): String? {
        for (token in params.split(";")) {
            val trimmed = token.trim()
            val kv = trimmed.split("=", limit = 2)
            if (kv.size == 2 && kv[0].trim().lowercase() == name) {
                return kv[1].trim()
            }
        }
        return null
    }

    private fun stripGoogleBitrateParams(params: String): String =
        params.split(";")
            .map { it.trim() }
            .filter { token ->
                if (token.isEmpty()) return@filter false
                val lower = token.lowercase()
                !lower.startsWith("x-google-min-bitrate=") &&
                    !lower.startsWith("x-google-start-bitrate=") &&
                    !lower.startsWith("x-google-max-bitrate=")
            }
            .joinToString(";")
}

