package io.github.rsgarrido.sazanami.online.metadata

import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.completed
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.consented
import io.github.rsgarrido.sazanami.online.OnlineClientTestEnvironment.Companion.json
import io.github.rsgarrido.sazanami.online.OnlineFeature
import io.github.rsgarrido.sazanami.online.OnlineOperationResult
import io.github.rsgarrido.sazanami.online.OnlineOperationScope
import io.github.rsgarrido.sazanami.online.catalog.MusicBrainzId
import io.github.rsgarrido.sazanami.online.catalog.OnlineCatalogResult
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingFixtures
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzRecordingSearchQuery
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseFixtures
import io.github.rsgarrido.sazanami.online.musicbrainz.MusicBrainzReleaseSearchQuery
import io.github.rsgarrido.sazanami.online.onlineClientTest
import io.github.rsgarrido.sazanami.ui.settings.OnlineFeatureSettingsCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The decision for every kind of build; the release and benchmark hooks are checked by the architecture test. */
class OnlineMetadataFeatureAvailabilityTest {
    @get:Rule val folder = TemporaryFolder()

    private val synthetic = OnlineMetadataFeatureAvailability.SYNTHETIC_SOURCE_ID
    private val source = MusicBrainzMetadataSource
    private val recording = MusicBrainzId.parse(MusicBrainzRecordingFixtures.RECORDING_ID)!!
    private val release = MusicBrainzId.parse(MusicBrainzReleaseFixtures.RELEASE_ID)!!

    @Test fun theRealProviderIsNotApprovedForRelease() {
        assertFalse(OnlineMetadataFeatureAvailability.PROVIDER_APPROVED_FOR_RELEASE)
        val current = OnlineMetadataFeatureAvailability.current.sourceOrNull
        assertSame(OnlineMetadataDevelopment.source, current)
        assertTrue("No build may reach the real provider yet", current == null || current.isSynthetic)
    }

    /** Debug builds list it for their synthetic source; release and benchmark builds have none. */
    @Test fun theCategoryIsListedInSettingsExactlyWhereItExists() {
        val listed = OnlineFeatureSettingsCatalog.available().any { it.feature == OnlineFeature.METADATA }
        assertEquals(OnlineMetadataFeatureAvailability.current.sourceOrNull != null, listed)
        val notApproved = OnlineMetadataFeatureAvailability.decide(false, null)
        assertTrue(OnlineFeatureSettingsCatalog.available(metadata = notApproved).none { it.feature == OnlineFeature.METADATA })
    }

    @Test fun withoutApprovalOnlyADeclaredSyntheticSourceIsAccepted() {
        val unavailable = OnlineMetadataFeatureAvailability.Unavailable
        assertSame("Release and benchmark builds", unavailable, OnlineMetadataFeatureAvailability.decide(false, null))
        val declared = FakeOnlineMetadataSource(synthetic, isSynthetic = true)
        assertSame(declared, OnlineMetadataFeatureAvailability.decide(false, declared).sourceOrNull)
        listOf(
            source,
            FakeOnlineMetadataSource(synthetic, isSynthetic = false),
            FakeOnlineMetadataSource(MusicBrainzMetadataSource.SOURCE_ID, isSynthetic = true)
        ).forEach { assertSame(unavailable, OnlineMetadataFeatureAvailability.decide(false, it)) }
        assertSame(source, OnlineMetadataFeatureAvailability.decide(true, declared).sourceOrNull)
        assertEquals(OnlineMetadataOrigin("musicbrainz", isSynthetic = false), source.origin)
    }

    @Test fun theRealSourceServesMetadataOperationsOnly() {
        val others = OnlineFeature.entries.toSet() - OnlineFeature.METADATA
        val steps = listOf<suspend OnlineOperationScope.() -> Any>(
            { source.findRecordings(this, MusicBrainzRecordingSearchQuery("a", "b"), 0) },
            { source.findReleases(this, MusicBrainzReleaseSearchQuery("a", "b"), 0) },
            { source.releasesOf(this, recording, 0) },
            { source.tracksOf(this, release) }
        )
        onlineClientTest(folder.root, record = consented(others)) { env ->
            steps.forEach { step ->
                others.forEach { assertTrue("$it", env.start(it, step).await() is OnlineOperationResult.Failed) }
                assertSame(OnlineOperationResult.NotAuthorized, env.start(OnlineFeature.METADATA, step).await())
            }
            assertTrue(env.connector.requests.isEmpty())
        }
    }

    /** The approved-later path, through the real client and transport with scripted answers. */
    @Test fun theRealSourceContinuesListsWhereTheyEnded() =
        onlineClientTest(folder.root, record = consented(setOf(OnlineFeature.METADATA))) { env ->
            env.respond(json(MusicBrainzRecordingFixtures.releasePage(MusicBrainzReleaseFixtures.release(), count = 4, offset = 3)))
            val page = completed(env.start(OnlineFeature.METADATA) { source.releasesOf(this, recording, 3) }.await())
            assertEquals(null, (page as OnlineCatalogResult.Found).value.nextOffset)
            assertTrue("offset=3" in env.connector.requests.single().url.query)
        }
}
