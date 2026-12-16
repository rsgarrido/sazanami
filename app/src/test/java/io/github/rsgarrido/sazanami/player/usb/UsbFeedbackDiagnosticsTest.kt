package io.github.rsgarrido.sazanami.player.usb

import io.github.rsgarrido.sazanami.player.IntegratedDirectPlaybackState
import io.github.rsgarrido.sazanami.player.formatIntegratedDirectPlayback
import java.nio.file.Files
import java.nio.file.Paths
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

/** Immutable numeric fixtures and production decoder/formatter. No worker, USB or hardware execution. */
class UsbFeedbackDiagnosticsTest {
    private fun source(path: String)=listOf(Paths.get("src/main",path),Paths.get("app/src/main",path)).first {Files.isRegularFile(it)}.toFile().readText()
    private fun row(seq: Long,raw: Long,at: Long=seq*1000,reason: Long=if(raw==0L) 2L else if(raw>379330L) 4L else 0L)=
        listOf(seq,at,raw,when(reason) {0L->0L;2L->2L;else->4L},reason,4L,4L,0L,0L,if(reason==0L) 1L else 0L,1000L,1L,6L,9L,0L)
    private fun words(rows: List<List<Long>> = emptyList(),fatal: Boolean=false): LongArray {
        val w=LongArray(UsbFeedbackDiagnostics.WORDS);w[28]=rows.size.toLong()
        rows.flatten().forEachIndexed {i,n->w[32+i]=n}
        if(fatal) {
            val last=rows.last();val first=rows[rows.size-3]
            val f=listOf(1L,1L,last[0],first[0],last[2],last[3],3L,44100L,1L,4L,6L,9L,last[1]-2000,last[1]-3000,
                last[1],1000L,21L,20L,0L,1L,21000L,12150L,last[1]-2900,1000L,1500L,2000L,2900L,3000L,
                rows.size.toLong(),first[1],379288L,0L)
            f.forEachIndexed {i,n->w[i]=n}
        }
        return w
    }
    private fun causal()=words(listOf(row(10,361264),row(11,379288),row(12,379616),row(13,380000),row(14,381000)),true)
    private fun packet(tail: LongArray=LongArray(272)): UsbIsoNativeSnapshot {
        val c=mapOf("version" to UsbIsoNativeStats.VERSION.toLong(),"generation" to 1L,"streamGeneration" to 2L,
            "state" to 7L,"stopReason" to (if(tail.getOrNull(1)==7L) 9L else 6L),
            "integrityMask" to (if(tail.getOrNull(0)==1L) when(tail[1]) {1L->1L shl 6;2L->1L shl 5;3L,7L->1L shl 2;else->1L shl 7} else 0L),
            "schedulerNominalRateHz" to 44100L,"formatChannels" to 2L,"formatBitsPerSample" to 16L)
        return UsbIsoNativeSnapshot(UsbIsoNativeStats.historicalFields.map {c[it] ?: 0L}.toLongArray()+tail,longArrayOf(),longArrayOf())
    }
    private fun rejected(w: LongArray) {try {UsbIsoNativeStats.decode(packet(w),1,2);fail("Malformed diagnostics accepted")} catch(_: IllegalArgumentException) {}}
    @Test fun completeFrozenRecordRetainsThirdNotShutdownEleventhAndSurvivesTerminalCopy() {
        val w=causal();val snapshot=packet(w);snapshot.numbers[42]=11L
        val result=UsbIsoNativeStats.decode(snapshot,1,2)
        val d=result.feedbackDiagnostics!!
        assertTrue(d.exists);assertEquals(3L,d.fatal[6]);assertEquals(11L,result.count("invalidStreak"))
        assertEquals(listOf(379616L,380000L,381000L),d.history.takeLast(3).map {it[2]})
        assertEquals(12L,d.fatal[3]);assertEquals(14L,d.fatal[2]);assertEquals(6L,d.fatal[10]);assertEquals(9L,d.fatal[11])
        assertEquals(12000L,d.fatal[12]);assertEquals(11000L,d.fatal[13]);assertEquals(1000L,d.fatal[15])
        snapshot.numbers.fill(0L) // The decoded terminal evidence owns copies, not the mutable JNI arrays.
        assertEquals(381000L,result.copy().feedbackDiagnostics!!.fatal[4]);assertEquals(5,d.history.size)
        val engine=UsbSilentTransportExperimentResult(1,2,UsbSilentTransportResolution(),transport=result)
        val report=formatIntegratedDirectPlayback(IntegratedDirectPlaybackState(engine=engine))
        assertTrue(report.contains("streak at decision=3"));assertTrue(report.contains("invalidStreak=11"))
        assertTrue(report.contains("PERSISTENT_INVALID_FEEDBACK"));assertFalse(result.verified)
        val inconsistent=packet(w).also {it.numbers[5]=0L}
        try {UsbIsoNativeStats.decode(inconsistent,1,2);fail("Fatal record without failed integrity accepted")} catch(_: IllegalArgumentException) {}
    }
    @Test fun validOnlyRecoveredIntermittentGradualAndAbruptHistoriesKeepOrderingAndAcceptance() {
        for(raws in listOf(listOf(361264L,361280L,361264L),listOf(361264L,379616L,361264L),
            listOf(379616L,361264L,379616L,361264L),listOf(361264L,365000L,370000L,375000L,379288L))) {
            val rows=raws.mapIndexed {i,raw->row(i+1L,raw)}
            val d=UsbIsoNativeStats.decode(packet(words(rows)),1,2).feedbackDiagnostics!!
            assertFalse(d.exists);assertEquals(raws,d.history.map {it[2]})
            assertEquals(raws.map {if(it>379330) 0L else 1L},d.history.map {it[9]})
        }
        val wrapped=(25L..40L).map {row(it,361264)}
        val d=UsbIsoNativeStats.decode(packet(words(wrapped)),1,2).feedbackDiagnostics!!
        assertEquals(16,d.history.size);assertEquals(25L,d.history.first()[0]);assertEquals(40L,d.history.last()[0])
        val abrupt=listOf(row(1,361264),row(2,420000),row(3,420000),row(4,420000))
        assertEquals(420000L,UsbIsoNativeStats.decode(packet(words(abrupt,true)),1,2).feedbackDiagnostics!!.fatal[4])
    }
    @Test fun copiedReportsKeepEnglishFramingAndTheSameEvidenceInEveryLanguage() {
        val absent = UsbIsoNativeStats.decode(packet(), 1, 2).feedbackDiagnostics!!
        val absentReport = formatFeedbackDiagnostics(absent)
        assertFalse(absent.exists)
        assertTrue(absent.history.isEmpty())
        assertTrue(absentReport.contains("NONE"))
        assertEquals(1, absentReport.trim().lines().size)
        assertFalse(absentReport.contains("seq |"))
        assertTrue(formatFeedbackDiagnostics(null).contains("UNAVAILABLE"))

        val native = UsbIsoNativeStats.decode(packet(causal()), 1, 2)
        val fatal = native.feedbackDiagnostics!!
        val engine = UsbSilentTransportExperimentResult(1, 2, UsbSilentTransportResolution(), transport = native)
        val state = IntegratedDirectPlaybackState(engine = engine)
        val evidence = formatFeedbackDiagnostics(fatal)
        val integrated = formatIntegratedDirectPlayback(state)
        assertTrue(integrated.contains("First fatal feedback decision"))
        assertTrue(integrated.contains(evidence))
        assertTrue(evidence.contains("IMPLAUSIBLE"))
        assertTrue(evidence.contains("accepted"))
        assertTrue(evidence.contains("379288"))
        assertTrue(evidence.contains("46299.80469"))
        assertTrue(evidence.contains("46339.84375"))
        assertTrue(evidence.contains("windowHz=41895.0..46305.0"))
        assertTrue(evidence.lines().size <= 27)
        assertFalse(evidence.contains("content://"))
        assertFalse(evidence.contains("/storage/"))

        val previousLocale = Locale.getDefault()
        try {
            for (locale in listOf(Locale.ENGLISH, Locale("es"), Locale.forLanguageTag("pt-BR"))) {
                Locale.setDefault(locale)
                assertEquals(locale.toLanguageTag(), evidence, formatFeedbackDiagnostics(fatal))
                assertEquals(locale.toLanguageTag(), integrated, formatIntegratedDirectPlayback(state))
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
