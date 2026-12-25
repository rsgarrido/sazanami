package io.github.rsgarrido.sazanami.architecture

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Static guardrails for the networking boundary. Production code reaches the internet only
 * through the online transport; playback and artwork stay local-only; and nothing outside the
 * explicit online entry points depends on the online package.
 *
 * Sources are scanned with comments and string literals removed, so documentation and messages
 * never trip a rule. Each exception is listed by file with its reason. Adding a provider or a
 * user-initiated online entry point means extending an allow-list here, deliberately.
 */
class OnlineNetworkingArchitectureTest {
    private val root = listOf(
        File("src/main/java/io/github/rsgarrido/sazanami"),
        File("app/src/main/java/io/github/rsgarrido/sazanami")
    ).first { it.isDirectory }

    private val sources: Map<String, KotlinSource> by lazy {
        root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .associate { file ->
                file.relativeTo(root).invariantSeparatorsPath to KotlinSource.parse(file.readText())
            }
    }

    private class Rule(val description: String, val pattern: Regex, val allowedIn: (String) -> Boolean)

    private fun only(vararg paths: String): (String) -> Boolean = { it in paths }
    private val nowhere: (String) -> Boolean = { false }
    private val onlinePackage: (String) -> Boolean = { it.startsWith("online/") }

    private val rules = listOf(
        Rule(
            "Platform HTTP connections belong to the online transport's connector",
            Regex("""\b(HttpsURLConnection|HttpURLConnection|URLConnection)\b|\.openConnection\s*\("""),
            only("online/OnlineHttpConnector.kt")
        ),
        Rule("URL streams bypass the transport", Regex("""\.openStream\s*\("""), nowhere),
        Rule(
            // The local-only Coil loader names OkHttp types only to reject every call.
            "OkHttp is referenced only by the local-only image loader",
            Regex("""\bokhttp3\b|\bOkHttp\w*"""),
            only("localonly/LocalOnlyImageLoader.kt")
        ),
        Rule(
            "Sockets and other network clients are not used",
            Regex(
                """\b(Socket|SSLSocket|SSLSocketFactory|SocketFactory|ServerSocket|DatagramSocket|SocketChannel|""" +
                    """DatagramChannel|HttpClient|WebView|WebViewClient|DownloadManager|Cronet\w*)\b|\bjava\.net\.http\b"""
            ),
            nowhere
        ),
        Rule(
            "Media3 network data sources are never used",
            Regex("""\b(DefaultHttpDataSource|HttpDataSource|OkHttpDataSource|CronetDataSource|RtmpDataSource|UdpDataSource)\b"""),
            nowhere
        ),
        Rule(
            // Its network route is replaced by a rejecting source there.
            "DefaultDataSource is wrapped only by the local-only data source",
            Regex("""\bDefaultDataSource\b"""),
            only("localonly/LocalOnlyDataSource.kt")
        ),
        Rule(
            "Coil image loaders are created only by the local-only factory",
            Regex("""\bImageLoader\s*\(|\bImageLoader\.Builder\b"""),
            only("localonly/LocalOnlyImageLoader.kt")
        ),
        Rule(
            "Only the transport creates the HTTPS connector",
            Regex("""\bHttpsUrlConnectionConnector\b"""),
            only("online/OnlineHttpConnector.kt", "online/OnlineHttpTransport.kt")
        ),
        Rule(
            "Only the operation manager obtains the shared transport",
            Regex("""\bOnlineHttpTransport\s*\.\s*getInstance\b"""),
            only("online/OnlineOperationManager.kt")
        ),
        Rule(
            "Transport, operations and staging stay inside the online package",
            Regex("""\b(OnlineHttpTransport|OnlineHttpConnector|OnlineOperationManager|OnlineDownloadStaging)\b"""),
            onlinePackage
        ),
        Rule(
            // The user-initiated entry points: created when the user opens a lyrics, artist picture,
            // album artwork or metadata search.
            "Only the explicit search composition points obtain the operation manager",
            Regex("""\bOnlineOperationManager\s*\.\s*getInstance\b"""),
            only(LYRICS_SEARCH_HOST, ARTIST_PICTURE_SEARCH_HOST, ALBUM_ARTWORK_SEARCH_HOST, METADATA_SEARCH_HOST, METADATA_BATCH_HOST)
        ),
        Rule(
            // Each provider is described once, in a file reviewed against its published terms.
            "Online providers are defined only in their approved descriptor files",
            Regex("""(?<!class )\bOnlineProviderDescriptor\s*\("""),
            only(LRCLIB_PROVIDER, MUSICBRAINZ_PROVIDER, WIKIMEDIA_PROVIDER, COVER_ART_PROVIDER)
        ),
        Rule(
            // Album artwork is stored on another host than the one that is asked for it.
            "Only the Cover Art Archive follows redirects to a host it cannot request",
            Regex("""\b(redirectOnlyPaths|redirectOnly)\s*="""),
            only("online/OnlineEndpointPolicy.kt", COVER_ART_PROVIDER, COVER_ART_REQUESTS)
        )
    )

    /**
     * Files allowed to depend on the online package: the package itself, the online settings and
     * diagnostics, and the backup restore that withdraws consent. Startup, playback, the media
     * session, widgets, Android Auto and library scanning never do, so none of them can start or
     * initialize online work.
     */
    private val onlineDependents = setOf(
        "ui/settings/OnlineSettingsController.kt",
        "ui/settings/OnlineFeaturesSettingsScreen.kt",
        "ui/settings/OnlineDiagnostics.kt",
        "viewmodel/MusicViewModel.kt",
        // The explicitly opened lyrics search interface and its pure presentation rules.
        "ui/lyrics/OnlineLyricsSearchScreen.kt",
        "ui/lyrics/OnlineLyricsSearchPresentation.kt",
        // The explicitly opened artist picture search, its pure presentation rules, and Picture
        // info with the picture menu that opens the search; no networking (asserted below).
        ARTIST_PICTURE_SEARCH_SCREEN,
        ARTIST_PICTURE_SEARCH_PRESENTATION,
        ARTIST_PICTURE_INFO,
        // The explicitly opened album artwork search and its pure presentation rules. Artwork
        // management opens it without depending on it, and artwork info reads local data only.
        ALBUM_ARTWORK_SEARCH_SCREEN,
        ALBUM_ARTWORK_SEARCH_PRESENTATION,
        // The explicitly opened metadata search and its pure presentation rules. The song editor
        // offers it through a slot, and depends on nothing of it.
        METADATA_SEARCH_SCREEN,
        METADATA_SEARCH_PRESENTATION,
        // The same for an album or several songs. The library's screens offer it through a callback
        // or an action of these files, and depend on nothing of it.
        METADATA_BATCH_SCREEN,
        METADATA_BATCH_GROUP_PANE,
        METADATA_BATCH_REVIEW_PANE,
        METADATA_BATCH_PRESENTATION,
        // Images from the device pass the same byte checks as downloads, and use nothing else of
        // it: no request, authorization or session (asserted below).
        LOCAL_ARTWORK_IMAGES
    )

    @Test
    fun networkingApisAreUsedOnlyWhereAllowed() {
        val violations = rules.flatMap { rule ->
            sources.filter { (path, source) -> !rule.allowedIn(path) && rule.pattern.containsMatchIn(source.code) }
                .keys.map { path -> "${rule.description}: $path" }
        }
        assertEquals(emptyList<String>(), violations)
    }

    @Test
    fun rulesStillMatchTheCodeTheyProtect() {
        // Guards against a rule silently matching nothing after a rename.
        fun matches(path: String, pattern: String) = Regex(pattern).containsMatchIn(source(path).code)
        assertTrue(matches("online/OnlineHttpConnector.kt", """\bHttpsURLConnection\b"""))
        assertTrue(matches("online/OnlineHttpTransport.kt", """\bHttpsUrlConnectionConnector\s*\("""))
        assertTrue(matches("localonly/LocalOnlyDataSource.kt", """\bDefaultDataSource\b"""))
        assertTrue(matches("localonly/LocalOnlyImageLoader.kt", """\bImageLoader\.Builder\b"""))
        assertTrue(matches("localonly/LocalOnlyImageLoader.kt", """\bokhttp3\b"""))
        assertTrue(matches(LRCLIB_PROVIDER, """\bOnlineProviderDescriptor\s*\("""))
        assertTrue(matches(MUSICBRAINZ_PROVIDER, """\bOnlineProviderDescriptor\s*\("""))
        assertTrue(matches(WIKIMEDIA_PROVIDER, """\bOnlineProviderDescriptor\s*\("""))
        assertTrue(matches("online/lyrics/LrclibClient.kt", """\bscope\s*\.\s*request\s*\("""))
        assertTrue(matches(MUSICBRAINZ_CLIENT, """\bscope\s*\.\s*request\s*\("""))
        assertTrue(matches(WIKIMEDIA_CLIENT, """\bscope\s*\.\s*request\s*\("""))
        assertTrue(matches(COVER_ART_PROVIDER, """\bOnlineProviderDescriptor\s*\("""))
        assertTrue(matches(COVER_ART_PROVIDER, """\bredirectOnlyPaths\s*="""))
        assertTrue(matches(COVER_ART_REQUESTS, """\bredirectOnly\s*="""))
        assertTrue(matches(COVER_ART_CLIENT, """\bscope\s*\.\s*request\s*\("""))
    }

    @Test
    fun catalogProvidersReachTheNetworkOnlyThroughAuthorizedOperations() {
        val catalogSources = sources.filterKeys { path -> CATALOG_PACKAGES.any(path::startsWith) }
        listOf(
            MUSICBRAINZ_PROVIDER, WIKIMEDIA_PROVIDER, COVER_ART_PROVIDER,
            MUSICBRAINZ_CLIENT, WIKIMEDIA_CLIENT, COVER_ART_CLIENT, ARTIST_PICTURE_SOURCE,
            ALBUM_ARTWORK_SOURCE, ALBUM_ARTWORK_DISCOVERY, ALBUM_ARTWORK_PREVIEW, METADATA_SOURCE, METADATA_COMPARISON
        ).forEach { path ->
            assertTrue("Expected $path to be found", path in catalogSources)
        }
        // Requests go through OnlineOperationScope, which holds the feature's ticket and uses the
        // shared throttle and transport. Nothing here starts work, keeps its own client or logs.
        // Shared instances are never obtained; the JDK's MessageDigest.getInstance (content
        // hashes of downloads) is a hash function lookup, not an online singleton.
        val bypass = Regex(
            """\b(OnlineHttpTransport|OnlineHttpConnector|OnlineProviderThrottle|OnlineSearchCache|""" +
                """OnlineDownloadStaging|OnlineOperationManager|OnlineAccessPolicy|CoroutineScope|GlobalScope|""" +
                """(?<!MessageDigest\.)getInstance|peekInstance|launch|async|Log|println|printStackTrace)\b"""
        )
        assertEquals(emptySet<String>(), catalogSources.filter { (_, source) -> bypass.containsMatchIn(source.code) }.keys)
        assertTrue(
            "The exception must not hide other getInstance calls",
            bypass.containsMatchIn("val transport = Holder.getInstance(context)") &&
                !bypass.containsMatchIn("val digest = MessageDigest.getInstance(algorithm)")
        )
        // Every client call takes an operation scope; each one sends at most one request.
        listOf(MUSICBRAINZ_CLIENT, WIKIMEDIA_CLIENT, COVER_ART_CLIENT).forEach { path ->
            val code = source(path).code
            val scoped = Regex("""\bsuspend\s+fun\s+\w+\s*\(\s*scope\s*:\s*OnlineOperationScope\b""").findAll(code).count()
            val functions = Regex("""\bsuspend\s+fun\b""").findAll(code).count()
            assertEquals("Every request function in $path needs an operation scope", functions, scoped)
        }
        // Each catalog provider is a single shared descriptor, so all features share its pacing.
        listOf(MUSICBRAINZ_PROVIDER, WIKIMEDIA_PROVIDER, COVER_ART_PROVIDER).forEach { path ->
            assertEquals(
                "$path must define exactly one descriptor",
                1,
                Regex("""(?<!class )\bOnlineProviderDescriptor\s*\(""").findAll(source(path).code).count()
            )
        }
    }

    @Test
    fun albumArtworkIsReachedOnlyThroughItsCompositionPointAndInterface() {
        // The category is listed by the settings and granted there; its entry points are offered by the host.
        assertEquals(
            setOf(
                MUSICBRAINZ_PROVIDER, COVER_ART_PROVIDER, ALBUM_ARTWORK_SOURCE, ALBUM_ARTWORK_SEARCH_CONTROLLER,
                ALBUM_ARTWORK_ASSIGNER, ALBUM_ARTWORK_EMBEDDER, ALBUM_ARTWORK_SEARCH_HOST, "ui/settings/OnlineSettingsController.kt"
            ),
            sources.filter { (_, s) -> Regex("""\bOnlineFeature\s*\.\s*ALBUM_ARTWORK\b""").containsMatchIn(s.code) }.keys
        )
        val releaseCalls = Regex("""\b(searchReleases|lookupRelease)\s*\(""")
        assertEquals(
            "Metadata finds albums as well, by requests of its own",
            setOf(
                MUSICBRAINZ_CLIENT, "online/musicbrainz/MusicBrainzRequests.kt",
                ALBUM_ARTWORK_SOURCE, ALBUM_ARTWORK_DISCOVERY, ALBUM_ARTWORK_SEARCH_CONTROLLER,
                METADATA_SOURCE, METADATA_PLAN_CONTROLLER
            ),
            sources.filter { (_, s) -> releaseCalls.containsMatchIn(s.code) }.keys
        )
        listOf(METADATA_SOURCE, METADATA_PLAN_CONTROLLER).forEach { path ->
            assertFalse("$path has no use for the other lookup", Regex("""\blookupRelease\s*\(""").containsMatchIn(source(path).code))
        }
        listOf("debug", "release", "benchmark").forEach { buildType ->
            assertFalse(releaseCalls.containsMatchIn(buildTypeSource(buildType, ARTIST_PICTURES_DEVELOPMENT_HOOK).code))
        }
        val coverArt = Regex("""\bCoverArt\w*|\bonline\.coverart\b""")
        val featurePackages = listOf(
            ALBUM_ARTWORK_PACKAGE, ALBUM_ARTWORK_SEARCH_PACKAGE, ALBUM_ARTWORK_ASSIGNMENT_PACKAGE, ALBUM_ARTWORK_EMBEDDING_PACKAGE,
            ALBUM_ARTWORK_WORKFLOW_PACKAGE
        )
        assertEquals(
            "The host and the interface only pass on which image the user chose",
            setOf(ALBUM_ARTWORK_SEARCH_HOST, ALBUM_ARTWORK_SEARCH_SCREEN),
            sources.filter { (path, s) ->
                (featurePackages + COVER_ART_PACKAGE).none(path::startsWith) && coverArt.containsMatchIn(s.code)
            }.keys
        )
        listOf(ALBUM_ARTWORK_SEARCH_HOST, ALBUM_ARTWORK_SEARCH_SCREEN).forEach { path ->
            assertEquals(
                setOf("CoverArtImageId"),
                Regex("""\bCoverArt\w*""").findAll(source(path).code).map { it.value }.toSet()
            )
        }
        val feature = Regex(
            """\bOnlineAlbumArtwork\w*|\bMusicBrainzCoverArtSource\b|\bonline\.albumartwork(search|assignment|embedding|workflow)?\b"""
        )
        assertEquals(
            setOf(
                ALBUM_ARTWORK_SEARCH_HOST, "viewmodel/MusicViewModel.kt", "ui/settings/OnlineSettingsController.kt",
                ALBUM_ARTWORK_SEARCH_SCREEN, ALBUM_ARTWORK_SEARCH_PRESENTATION, ALBUM_ARTWORK_MANAGEMENT
            ),
            sources.filter { (path, s) -> featurePackages.none(path::startsWith) && feature.containsMatchIn(s.code) }.keys
        )
        val sessions = Regex(
            """(?<!class )\b(OnlineAlbumArtworkSearchController|OnlineAlbumArtworkAssigner|OnlineAlbumArtworkEmbedder|""" +
                """OnlineAlbumArtworkWorkflow)\s*\("""
        )
        assertEquals(setOf(ALBUM_ARTWORK_SEARCH_HOST), sources.filter { (_, s) -> sessions.containsMatchIn(s.code) }.keys)
        assertEquals("One of each", 4, sessions.findAll(source(ALBUM_ARTWORK_SEARCH_HOST).code).count())
        mapOf("debug" to setOf(ALBUM_ARTWORK_DEVELOPMENT_HOOK), "release" to emptySet<String>(), "benchmark" to emptySet<String>())
            .forEach { (buildType, expected) ->
                val users = buildTypeSources(buildType)
                    .filter { (_, s) -> coverArt.containsMatchIn(s.code) || releaseCalls.containsMatchIn(s.code) }
                assertEquals("$buildType may use album artwork only in its hook", expected, users.keys)
            }
    }

    @Test
    fun theAlbumArtworkCompositionPointCreatesOnlineInfrastructureOnlyOnExplicitOpen() {
        val host = source(ALBUM_ARTWORK_SEARCH_HOST).code
        assertTrue(Regex("""createWorkflow\s*=\s*\{[^}]*OnlineOperationManager\s*\.\s*getInstance""").containsMatchIn(host))
        assertEquals(1, Regex("""\bOnlineOperationManager\s*\.\s*getInstance\b""").findAll(host).count())
        assertTrue(Regex("""policy\s*=\s*\{\s*OnlineAccessPolicy\s*\.\s*getInstance""").containsMatchIn(host))
        assertEquals("Only an explicit open creates it", 1, Regex("""\bcreateWorkflow\s*\(""").findAll(host).count())
        assertEquals(
            setOf("viewmodel/MusicViewModel.kt"),
            sources.filter { (_, s) ->
                Regex("""\bOnlineAlbumArtworkSearchHost\s*\.\s*forApplication\b""").containsMatchIn(s.code)
            }.keys
        )
    }

    @Test
    fun theAlbumArtworkWorkflowOnlyKeepsTheSessionAndTheAssignerInStep() {
        val workflow = sources.filterKeys { it.startsWith(ALBUM_ARTWORK_WORKFLOW_PACKAGE) }
        assertTrue("Expected the workflow sources", ALBUM_ARTWORK_WORKFLOW in workflow)
        // No request, authorization, staging or persistence of its own.
        val bypass = Regex(
            """\b(OnlineHttpTransport|OnlineHttpConnector|OnlineOperationManager|OnlineOperationScope|OnlineAccessPolicy|""" +
                """OnlineDownloadStaging|MusicBrainzClient|CoverArtArchiveClient|OnlineAlbumArtworkSource|AlbumArtworkRepository|""" +
                """AlbumArtworkChange|AlbumArtworkFileAssetStore|AppDatabase|\w+Dao|LibraryController|GlobalScope|getInstance|""" +
                """contentResolver|Uri|ImageRequest|AsyncImage|coil3?|Log|println|printStackTrace)\b"""
        )
        assertEquals(emptySet<String>(), workflow.filter { (_, s) -> bypass.containsMatchIn(s.code) }.keys)
        val code = source(ALBUM_ARTWORK_WORKFLOW).code
        assertEquals(1, Regex("""\bassigner\s*\.\s*confirm\s*\(""").findAll(code).count())
        assertEquals(1, Regex("""\bassigner\s*\.\s*review\s*\(""").findAll(code).count())
        assertEquals(1, Regex("""\bembedder\s*\.\s*confirm\s*\(""").findAll(code).count())
        assertEquals(1, Regex("""\bembedder\s*\.\s*review\s*\(""").findAll(code).count())
        // The picture is read from the verified file, the same one that is stored or embedded.
        assertTrue(Regex("""\bdecoder\s*\.\s*decode\s*\(\s*preview\s*\.\s*file\b""").containsMatchIn(code))
    }

    @Test
    fun onlineAlbumArtworkStaysReleaseBlockedAndSyntheticResultsStayInDebugBuilds() {
        assertTrue(Regex("""\bPROVIDER_APPROVED_FOR_RELEASE\s*=\s*false\b""").containsMatchIn(source(ALBUM_ARTWORK_SOURCE).code))
        val noSource = Regex("""\bval\s+source\s*:\s*OnlineAlbumArtworkSource\?\s*=\s*null\b""")
        listOf("release", "benchmark").forEach { buildType ->
            val hook = buildTypeSource(buildType, ALBUM_ARTWORK_DEVELOPMENT_HOOK)
            assertTrue("$buildType must declare no development source", noSource.containsMatchIn(hook.code))
            assertFalse("$buildType must not contain synthetic results", Regex("""\bSynthetic\w*""").containsMatchIn(hook.code))
        }
        val debug = buildTypeSource("debug", ALBUM_ARTWORK_DEVELOPMENT_HOOK)
        assertTrue(
            Regex("""\bval\s+source\s*:\s*OnlineAlbumArtworkSource\?\s*=\s*SyntheticOnlineAlbumArtworkSource\b""").containsMatchIn(debug.code)
        )
        // Synthetic results are made up locally: no request, transport or client of any kind.
        val networking = Regex(
            """\b(MusicBrainzClient|CoverArtArchiveClient|MusicBrainzRequests|CoverArtRequests|OnlineHttpTransport|""" +
                """OnlineHttpConnector|OnlineOperationManager|OnlineAccessPolicy|HttpsURLConnection|HttpURLConnection|""" +
                """URLConnection|Socket|okhttp3|OkHttp\w*|GlobalScope)\b|\.\s*(request|stage|fetchBytes)\s*\("""
        )
        assertFalse(networking.containsMatchIn(debug.code))
        assertTrue(debug.strings.none { Regex("""(?i)\b(https?|wss?|ftp)://""").containsMatchIn(it) })
        assertEquals(
            emptySet<String>(),
            sources.filter { (_, s) -> Regex("""\bSyntheticOnlineAlbumArtworkSource\b""").containsMatchIn(s.code) }.keys
        )
    }

    /** The sources of online metadata discovery, with the local read it compares against. */
    private fun metadataDiscoverySources(): Map<String, KotlinSource> {
        val found = sources.filterKeys { path ->
            path.startsWith(METADATA_PACKAGE) || path.startsWith(METADATA_SEARCH_PACKAGE) ||
                path.startsWith(METADATA_PLANNING_PACKAGE) || path == EMBEDDED_METADATA_REVIEW
        }
        listOf(
            METADATA_SOURCE, METADATA_COMPARISON, METADATA_SEARCH_CONTROLLER, METADATA_PLAN_CONTROLLER, EMBEDDED_METADATA_REVIEW
        ).forEach { path ->
            assertTrue("Expected $path to be found", path in found)
        }
        return found
    }

    @Test
    fun metadataIsReachedOnlyThroughItsCompositionPointAndInterface() {
        assertEquals(
            "The category is listed by the settings and granted there; its entry point is offered by the host",
            setOf(
                MUSICBRAINZ_PROVIDER, METADATA_SOURCE, METADATA_SEARCH_CONTROLLER, METADATA_PLAN_CONTROLLER, METADATA_APPLIER,
                METADATA_BATCH_APPLIER, METADATA_SEARCH_HOST, METADATA_BATCH_HOST,
                "ui/settings/OnlineSettingsController.kt"
            ),
            sources.filter { (_, s) -> Regex("""\bOnlineFeature\s*\.\s*METADATA\b""").containsMatchIn(s.code) }.keys
        )
        val featurePackages = listOf(
            METADATA_PACKAGE, METADATA_SEARCH_PACKAGE, METADATA_PLANNING_PACKAGE, METADATA_APPLICATION_PACKAGE, METADATA_WORKFLOW_PACKAGE,
            METADATA_BATCH_PACKAGE
        )
        val feature = Regex("""\bMusicBrainzMetadataSource\b|\bonline\.(OnlineMetadata\w*|metadata(search|planning|application|workflow|batch)?\b)""")
        assertEquals(
            "No library, playback or background code uses it",
            setOf(
                METADATA_SEARCH_HOST, METADATA_BATCH_HOST, "viewmodel/MusicViewModel.kt", "ui/settings/OnlineSettingsController.kt",
                METADATA_SEARCH_SCREEN, METADATA_SEARCH_PRESENTATION
            ) + METADATA_BATCH_INTERFACE,
            sources.filter { (path, s) -> featurePackages.none(path::startsWith) && feature.containsMatchIn(s.code) }.keys
        )
        // One entry point, in the editor of a single song.
        val entry = Regex("""(?<!fun )\bOnlineMetadataSearchEntry\s*\(""")
        assertEquals(
            setOf("ui/MusicMetadataPresentation.kt"),
            sources.filter { (_, s) -> entry.containsMatchIn(s.code) }.keys
        )
        assertEquals(1, entry.findAll(source("ui/MusicMetadataPresentation.kt").code).count())
        val sessions = Regex("""(?<!class )\b(OnlineMetadataSearchController|OnlineMetadataWorkflow)\s*\(|\bOnlineMetadataApplier\s*\.\s*forEdits\s*\(""")
        assertEquals(setOf(METADATA_SEARCH_HOST, METADATA_BATCH_HOST), sources.filter { (_, s) -> sessions.containsMatchIn(s.code) }.keys)
        assertEquals("One of each", 3, sessions.findAll(source(METADATA_SEARCH_HOST).code).count())
        assertEquals(
            "Among several songs one is looked up with the same session, which writes nothing there",
            listOf("OnlineMetadataSearchController("),
            sessions.findAll(source(METADATA_BATCH_HOST).code).map { it.value }.toList()
        )
    }

    @Test
    fun plansForSeveralSongsAreMadeShownAndAppliedOnlyWhereTheUserOpenedThem() {
        val planning = Regex("""\bmetadataplanning\b|\bOnlineMetadataPlan\w*|\bOnlineTrackMatch(er|ing)\b""")
        assertEquals(
            "Only what the user opened uses a plan",
            setOf(METADATA_BATCH_HOST, METADATA_BATCH_WORKFLOW, METADATA_BATCH_WORKFLOW_MODELS) +
                (METADATA_BATCH_INTERFACE - METADATA_BATCH_REVIEW_PANE),
            sources.filter { (path, s) ->
                !path.startsWith(METADATA_PLANNING_PACKAGE) && !path.startsWith(METADATA_BATCH_PACKAGE) && planning.containsMatchIn(s.code)
            }.keys
        )
        val batch = Regex("""\bmetadatabatch\b|\bOnlineMetadataBatch\w*""")
        assertEquals(
            "No other screen, host or background code creates, shows or starts a batch",
            setOf(
                METADATA_BATCH_HOST, METADATA_BATCH_WORKFLOW, METADATA_BATCH_WORKFLOW_MODELS, METADATA_BATCHES, "viewmodel/MusicViewModel.kt",
                // They place the dialog and the notice of a batch that goes on, and know nothing else of either.
                "ui/MusicRoute.kt", "ui/MusicScreen.kt"
            ) + METADATA_BATCH_INTERFACE,
            sources.filter { (path, s) -> !path.startsWith(METADATA_BATCH_PACKAGE) && batch.containsMatchIn(s.code) }.keys
        )
        assertTrue("The rule still recognizes one", batch.containsMatchIn(source(METADATA_BATCH_APPLIER).code))
        assertTrue("The rule still recognizes one", planning.containsMatchIn(source(METADATA_PLAN_CONTROLLER).code))
        // A plan is held in memory alone, and the selection in it is left to whoever confirms it later.
        val outOfScope = Regex(
            """\b(SharedPreferences|DataStore|SavedStateHandle|Parcelable|Serializable|OnlineMetadataApplier|ReviewedTextFiles|""" +
                """reviewedTextFiles|Composable|ViewModel|CoverArt\w*|LrclibClient|OnlineLyricsSource)\b|""" +
                """\.\s*(withSelection|withShortcut|confirm|fetchBytes)\s*\("""
        )
        val sessions = sources.filterKeys { it.startsWith(METADATA_PLANNING_PACKAGE) }
        assertEquals(emptySet<String>(), sessions.filter { (_, s) -> outOfScope.containsMatchIn(s.code) }.keys)
        assertEquals(
            "What compares and plans starts nothing",
            setOf(METADATA_PLAN_CONTROLLER),
            sessions.filter { (_, s) -> Regex("""\b(CoroutineScope|OnlineOperationManager|launch|async)\b""").containsMatchIn(s.code) }.keys
        )
    }

    @Test
    fun theMetadataCompositionPointCreatesOnlineInfrastructureOnlyOnExplicitOpen() {
        val host = source(METADATA_SEARCH_HOST).code
        assertTrue(Regex("""createWorkflow\s*=\s*\{[^}]*OnlineOperationManager\s*\.\s*getInstance""").containsMatchIn(host))
        assertEquals(1, Regex("""\bOnlineOperationManager\s*\.\s*getInstance\b""").findAll(host).count())
        assertTrue(Regex("""policy\s*=\s*\{\s*OnlineAccessPolicy\s*\.\s*getInstance""").containsMatchIn(host))
        assertEquals("Only an explicit open creates it", 1, Regex("""\bcreateWorkflow\s*\(""").findAll(host).count())
        assertEquals(
            setOf("viewmodel/MusicViewModel.kt"),
            sources.filter { (_, s) -> Regex("""\bOnlineMetadataSearchHost\s*\.\s*forApplication\b""").containsMatchIn(s.code) }.keys
        )
    }

    @Test
    fun theBatchCompositionPointCreatesInfrastructureOnlyOnExplicitOpenAndOneApplierForTheProcess() {
        val host = source(METADATA_BATCH_HOST).code
        assertTrue(Regex("""createWorkflow\s*=\s*\{[^}]*OnlineOperationManager\s*\.\s*getInstance""").containsMatchIn(host))
        assertEquals(1, Regex("""\bOnlineOperationManager\s*\.\s*getInstance\b""").findAll(host).count())
        assertTrue(Regex("""policy\s*=\s*\{\s*OnlineAccessPolicy\s*\.\s*getInstance""").containsMatchIn(host))
        assertEquals("Only an explicit open creates it", 1, Regex("""\bcreateWorkflow\s*\(""").findAll(host).count())
        fun users(pattern: String) = sources.filter { (_, s) -> Regex(pattern).containsMatchIn(s.code) }.keys
        assertEquals(setOf("viewmodel/MusicViewModel.kt"), users("""\bOnlineMetadataBatchHost\s*\.\s*forApplication\b"""))
        assertEquals(
            setOf(METADATA_BATCH_HOST),
            users("""(?<!class )\b(OnlineMetadataPlanController|OnlineMetadataBatchSelector|OnlineMetadataBatchWorkflow)\s*\(""")
        )
        // Writing with the editors' own access to files, and from the one holder of the process, which asks for it once.
        assertEquals(setOf(METADATA_BATCH_HOST), users("""\bOnlineMetadataBatchApplier\s*\.\s*forEdits\b"""))
        assertEquals(setOf(METADATA_BATCH_APPLIER), users("""(?<!class )\bOnlineMetadataBatchApplier\s*\("""))
        assertTrue(Regex("""\bbatches\s*\.\s*obtain\s*\{\s*OnlineMetadataBatchApplier\s*\.\s*forEdits\b""").containsMatchIn(host))
        assertEquals(setOf(METADATA_BATCHES), users("""(?<!class )\bOnlineMetadataBatches\s*\("""))
        assertEquals(1, Regex("""(?<!class )\bOnlineMetadataBatches\s*\(""").findAll(source(METADATA_BATCHES).code).count())
    }

    @Test
    fun theMetadataWorkflowOnlyKeepsTheSessionAndTheApplierInStep() {
        val workflow = sources.filterKeys { it.startsWith(METADATA_WORKFLOW_PACKAGE) }
        assertTrue("Expected the workflow sources", METADATA_WORKFLOW in workflow && METADATA_BATCH_WORKFLOW in workflow)
        // No request, authorization, file access, library or persistence of its own.
        val bypass = Regex(
            """\b(OnlineHttpTransport|OnlineHttpConnector|OnlineOperationManager|OnlineOperationScope|OnlineAccessPolicy|""" +
                """OnlineDownloadStaging|MusicBrainzClient|OnlineMetadataSource|TagEditorRepository|MetadataEdits|ReviewedTextFiles|""" +
                """\w*FileWriter|JournaledFileCommit|SettledWritePublisher|AppDatabase|\w+Dao|LibraryController|SavedStateHandle|""" +
                """SharedPreferences|DataStore|GlobalScope|getInstance|contentResolver|MediaStore|Uri|File|Log|println|printStackTrace)\b"""
        )
        assertEquals(emptySet<String>(), workflow.filter { (_, s) -> bypass.containsMatchIn(s.code) }.keys)
        mapOf(METADATA_WORKFLOW to listOf("session"), METADATA_BATCH_WORKFLOW to listOf("discovery", "single")).forEach { (path, searches) ->
            val code = source(path).code
            assertEquals("$path: one decision, one write", 1, Regex("""\bapplier\s*\.\s*confirm\s*\(""").findAll(code).count())
            assertEquals(path, 1, Regex("""\bapplier\s*\.\s*review\s*\(""").findAll(code).count())
            searches.forEach { search ->
                assertEquals("$path $search", 1, Regex("""\b$search\s*\.\s*search\s*\(""").findAll(code).count())
            }
        }
    }

    @Test
    fun metadataDiscoveryHasNoWayToWriteAMusicFileOrTheLibrary() {
        val writing = Regex(
            """\b(TagEditorRepository|MetadataEdits|JournaledFileCommit|\w*FileWriter|\w*MetadataWriter|IffFileRebuilder|""" +
                """writeExplicitMetadataPatch|BatchMetadataExecutor|BatchMetadataOwnWrites|SettledWritePublisher|""" +
                """StoredLibraryRefresh|LibraryController|AppDatabase|\w+Dao|\w+Repository|VisualAsset\w*|Backup\w*|""" +
                """RandomAccessFile|FileOutputStream|FileChannel|contentResolver|ContentResolver|MediaStore|MediaScannerConnection|""" +
                """createTempFile|OnlineDownloadStaging)\b|""" +
                """\.\s*(write\w*|setField|addField|deleteField|createField|commit|delete|renameTo|copyTo|outputStream|stage\w*)\s*\("""
        )
        assertEquals(emptySet<String>(), metadataDiscoverySources().filter { (_, s) -> writing.containsMatchIn(s.code) }.keys)
        // The rule still recognizes what it is there to prevent.
        listOf("data/ArtworkMetadataFileWriter.kt", "data/TagEditorRepository.kt", "data/JournaledFileCommit.kt").forEach { path ->
            assertTrue("$path writes files", writing.containsMatchIn(source(path).code))
        }
    }

    @Test
    fun metadataIsAppliedOnlyFromConfirmedReviewsThroughTheJournaledWriter() {
        val application = sources.filterKeys { it.startsWith(METADATA_APPLICATION_PACKAGE) }
        assertTrue("Expected the metadata applier", METADATA_APPLIER in application)
        // No tag, file, journal, database or backup access of its own, and no provider, request or search.
        val outOfScope = Regex(
            """\b(TagEditorRepository|JournaledFileCommit|\w*FileWriter|\w*MetadataWriter|IffFileRebuilder|MetadataTagIO|""" +
                """jaudiotagger|writeExplicitMetadataPatch|BatchMetadataExecutor|BatchPlanExecutor|LibraryController|AppDatabase|""" +
                """\w+Dao|Backup\w*|SharedPreferences|DataStore|SavedStateHandle|RandomAccessFile|FileOutputStream|contentResolver|""" +
                """ContentResolver|MediaStore|Uri|URL|getInstance|OnlineHttpTransport|OnlineHttpConnector|OnlineAccessPolicy|""" +
                """OnlineDownloadStaging|MusicBrainz\w*|OnlineMetadataDevelopment|GlobalScope|Log|println)\b|""" +
                """\.\s*(request|stage|fetchBytes|search|selectRecording|selectRelease|selectTrack|setSelected|selectFields|open)\s*\("""
        )
        assertEquals(emptySet<String>(), application.filter { (_, s) -> outOfScope.containsMatchIn(s.code) }.keys)
        val applier = source(METADATA_APPLIER).code
        assertEquals(1, Regex("""\bmanager\s*\.\s*start\s*\(""").findAll(applier).count())
        assertEquals(1, Regex("""\bmanager\s*\.\s*start\s*\(\s*OnlineFeature\s*\.\s*METADATA\b""").findAll(applier).count())
        // One place writes, with a guard, and the metadata editors' repository is the only implementation.
        val writes = Regex("""\bfiles\s*\.\s*write\s*\(""")
        assertEquals(
            setOf(METADATA_FILE_WRITES),
            sources.filter { (path, s) ->
                (path.startsWith(METADATA_APPLICATION_PACKAGE) || path.startsWith(METADATA_BATCH_PACKAGE)) && writes.containsMatchIn(s.code)
            }.keys
        )
        assertEquals(1, writes.findAll(source(METADATA_FILE_WRITES).code).count())
        assertEquals(
            "One song and several alike",
            setOf(METADATA_FILE_WRITES, METADATA_APPLIER, METADATA_BATCH_APPLIER),
            sources.filter { (_, s) -> Regex("""\bOnlineMetadataFileWrites\b""").containsMatchIn(s.code) }.keys
        )
        assertEquals(
            setOf("data/TagEditorRepository.kt"),
            sources.filter { (_, s) -> Regex("""\bobject\s*:\s*ReviewedTextFiles\b|\)\s*:\s*ReviewedTextFiles\s*\{""").containsMatchIn(s.code) }.keys
        )
        assertEquals(
            "Nothing else writes reviewed values",
            setOf("data/TagEditorRepository.kt", METADATA_APPLIER, METADATA_BATCH_APPLIER),
            sources.filter { (_, s) -> Regex("""\breviewedTextFiles\s*\(""").containsMatchIn(s.code) }.keys
        )
        // Only the source this build offers, and made-up values in debug builds alone.
        assertTrue(Regex("""\bavailability\s*\.\s*sourceOrNull\b""").containsMatchIn(source(METADATA_FILE_WRITES).code))
        listOf(METADATA_APPLIER, METADATA_BATCH_APPLIER).forEach { path ->
            val code = source(path).code
            assertTrue(path, Regex("""\ballowsSynthetic\s*:\s*Boolean\s*=\s*BuildConfig\s*\.\s*DEBUG\b""").containsMatchIn(code))
            assertFalse("$path: nobody overrides that default", Regex("""\ballowsSynthetic\s*=""").containsMatchIn(code))
        }
        // Applied by the workflow alone; the interface only shows reviews and outcomes.
        assertEquals(
            setOf(
                METADATA_SEARCH_HOST, METADATA_WORKFLOW, "online/metadataworkflow/OnlineMetadataWorkflowModels.kt",
                METADATA_SEARCH_SCREEN, METADATA_SEARCH_PRESENTATION
            ),
            sources.filter { (path, s) ->
                !path.startsWith(METADATA_APPLICATION_PACKAGE) && Regex("""\bOnlineMetadataAppli\w*""").containsMatchIn(s.code)
            }.keys
        )
    }

    @Test
    fun severalFilesAreWrittenOnlyFromAConfirmedBatchAndPublishedTogether() {
        val batch = sources.filterKeys { it.startsWith(METADATA_BATCH_PACKAGE) }
        assertTrue("Expected the batch sources", METADATA_BATCH_APPLIER in batch && METADATA_BATCH_SELECTOR in batch)
        // No tag, file, journal, database, stored state or backup of its own, and no provider, request or mapping.
        val outOfScope = Regex(
            """\b(TagEditorRepository|JournaledFileCommit|\w*FileWriter|\w*MetadataWriter|IffFileRebuilder|MetadataTagIO|""" +
                """jaudiotagger|writeExplicitMetadataPatch|BatchMetadataExecutor|BatchPlanExecutor|OnlineMetadataApplier|""" +
                """LibraryController|StoredLibraryRefresh|AppDatabase|\w+Dao|Backup\w*|SharedPreferences|DataStore|SavedStateHandle|""" +
                """Parcelable|Serializable|RandomAccessFile|FileOutputStream|contentResolver|ContentResolver|MediaStore|""" +
                """MediaScannerConnection|File|Uri|URL|getInstance|OnlineHttpTransport|OnlineHttpConnector|OnlineAccessPolicy|""" +
                """OnlineDownloadStaging|OnlineMetadataSource|MusicBrainzClient|OnlineMetadataDevelopment|GlobalScope|Composable|""" +
                """ViewModel|Log|println|printStackTrace)\b|""" +
                """\.\s*(request|stage|fetchBytes|search|selectRelease|assign|unassign|preparePlan|openAlbum|openSongs)\s*\("""
        )
        assertEquals(emptySet<String>(), batch.filter { (_, s) -> outOfScope.containsMatchIn(s.code) }.keys)
        assertEquals(
            "What is selected and reviewed starts nothing",
            setOf(METADATA_BATCH_APPLIER),
            batch.filter { (_, s) -> Regex("""\b(OnlineOperationManager|SettledWritePublisher|ReviewedTextFiles)\b""").containsMatchIn(s.code) }.keys
        )
        assertEquals(
            "Only the selector selects, and only on request",
            setOf(METADATA_BATCH_SELECTOR),
            batch.filter { (_, s) -> Regex("""\.\s*(withSelection|withShortcut)\s*\(""").containsMatchIn(s.code) }.keys
        )
        // One operation for the whole batch, and one place each that writes a file and has the library follow.
        val applier = source(METADATA_BATCH_APPLIER).code
        fun count(pattern: String) = Regex(pattern).findAll(applier).count()
        assertEquals(1, count("""\bmanager\s*\.\s*start\s*\("""))
        assertEquals(1, count("""\bmanager\s*\.\s*start\s*\(\s*OnlineFeature\s*\.\s*METADATA\b"""))
        assertEquals(1, count("""\bwrites\s*\.\s*write\s*\("""))
        assertEquals(1, count("""\bpublisher\s*\.\s*scan\s*\("""))
        assertEquals(1, count("""\bpublisher\s*\.\s*refresh\s*\("""))
        assertEquals("Never one file at a time", 0, count("""\bpublisher\s*\.\s*publish\w*\s*\("""))
    }

    /** With a slot or marks of its own, a kind of batch would neither keep the others from beginning nor be kept by them. */
    @Test
    fun allBatchesOfTheProcessShareOneSlotAndOnePlaceForTheirMarks() {
        val created = Regex("""(?<!class )\b(BatchMetadataSlot|FileBatchInterruptionStore)\s*\(""")
        assertEquals(setOf("controller/MetadataEdits.kt"), sources.filter { (_, s) -> created.containsMatchIn(s.code) }.keys)
        assertEquals("One of each", 2, created.findAll(source("controller/MetadataEdits.kt").code).count())
        assertEquals(
            "Writes to a single file are not held up by it",
            setOf(
                "data/BatchMetadataSlot.kt", "data/BatchMetadataOperationController.kt", "controller/MetadataEdits.kt", METADATA_BATCH_APPLIER
            ),
            sources.filter { (_, s) -> Regex("""\bBatchMetadataSlot\b|\bbatchSlot\b""").containsMatchIn(s.code) }.keys
        )
        val wiring = Regex("""\bslot\s*=\s*edits\s*\.\s*batchSlot\b|\binterruptions\s*=\s*edits\s*\.\s*batchInterruptions\b""")
        assertEquals(2, wiring.findAll(source(METADATA_BATCH_APPLIER).code).count())
    }

    @Test
    fun metadataSessionsReachTheProviderOnlyThroughExplicitOperations() {
        val discovery = metadataDiscoverySources()
        val bypass = Regex(
            """\b(OnlineHttpTransport|OnlineHttpConnector|OnlineHttpRequest|OnlineProviderThrottle|OnlineSearchCache|""" +
                """OnlineAccessPolicy|GlobalScope|getInstance|peekInstance|Log|println|printStackTrace|CoverArt\w*|""" +
                """ArtistPicture\w*|Wikimedia\w*)\b"""
        )
        assertEquals(emptySet<String>(), discovery.filter { (_, s) -> bypass.containsMatchIn(s.code) }.keys)
        assertEquals(
            setOf(METADATA_SOURCE),
            discovery.filter { (_, s) -> Regex("""\bMusicBrainzClient\s*\.""").containsMatchIn(s.code) }.keys
        )
        val calls = Regex("""\b(searchRecordings|browseReleases|lookupReleaseTracks)\s*\(""")
        assertEquals(
            setOf(MUSICBRAINZ_CLIENT, "online/musicbrainz/MusicBrainzRequests.kt", METADATA_SOURCE, METADATA_SEARCH_CONTROLLER),
            sources.filter { (_, s) -> calls.containsMatchIn(s.code) }.keys
        )
        // One place starts operations, for this feature alone, and each request is made in one place.
        val controller = source(METADATA_SEARCH_CONTROLLER).code
        assertEquals(1, Regex("""\bmanager\s*\.\s*start\s*\(""").findAll(controller).count())
        assertEquals(1, Regex("""\bmanager\s*\.\s*start\s*\(\s*OnlineFeature\s*\.\s*METADATA\b""").findAll(controller).count())
        listOf("findRecordings", "releasesOf", "tracksOf").forEach { call ->
            assertEquals(call, 1, Regex("""\bsource\s*\.\s*$call\s*\(\s*this\b""").findAll(controller).count())
        }
        // Likewise for several files at once, which are never looked up one by one.
        val planner = source(METADATA_PLAN_CONTROLLER).code
        assertEquals(1, Regex("""\bmanager\s*\.\s*start\s*\(""").findAll(planner).count())
        assertEquals(1, Regex("""\bmanager\s*\.\s*start\s*\(\s*OnlineFeature\s*\.\s*METADATA\b""").findAll(planner).count())
        listOf("findReleases", "tracksOf").forEach { call ->
            assertEquals(call, 1, Regex("""\bsource\s*\.\s*$call\s*\(\s*this\b""").findAll(planner).count())
        }
        assertFalse(Regex("""\.\s*(findRecordings|releasesOf)\s*\(""").containsMatchIn(planner))
        // The length is compared here and has no place in a request.
        val requests = source("online/musicbrainz/MusicBrainzRequests.kt").code
        assertFalse(Regex("""(?i)\w*(duration|length)Millis\b|\bdur\b""").containsMatchIn(requests))
    }

    @Test
    fun onlineMetadataStaysReleaseBlockedAndSyntheticResultsStayInDebugBuilds() {
        assertTrue(Regex("""\bPROVIDER_APPROVED_FOR_RELEASE\s*=\s*false\b""").containsMatchIn(source(METADATA_SOURCE).code))
        val noSource = Regex("""\bval\s+source\s*:\s*OnlineMetadataSource\?\s*=\s*null\b""")
        listOf("release", "benchmark").forEach { buildType ->
            val hook = buildTypeSource(buildType, METADATA_DEVELOPMENT_HOOK)
            assertTrue("$buildType must declare no development source", noSource.containsMatchIn(hook.code))
            assertFalse("$buildType must not contain synthetic results", Regex("""\bSynthetic\w*""").containsMatchIn(hook.code))
        }
        val debug = buildTypeSource("debug", METADATA_DEVELOPMENT_HOOK)
        assertTrue(
            Regex("""\bval\s+source\s*:\s*OnlineMetadataSource\?\s*=\s*SyntheticOnlineMetadataSource\b""").containsMatchIn(debug.code)
        )
        // Synthetic results are made up locally: no request, transport or client of any kind.
        val networking = Regex(
            """\b(MusicBrainzClient|MusicBrainzRequests|OnlineHttpTransport|OnlineHttpConnector|OnlineOperationManager|""" +
                """OnlineAccessPolicy|HttpsURLConnection|HttpURLConnection|URLConnection|Socket|okhttp3|OkHttp\w*|""" +
                """GlobalScope)\b|\.\s*(request|stage|fetchBytes)\s*\("""
        )
        assertFalse(networking.containsMatchIn(debug.code))
        assertTrue(debug.strings.none { Regex("""(?i)\b(https?|wss?|ftp)://""").containsMatchIn(it) })
        assertEquals(
            emptySet<String>(),
            sources.filter { (_, s) -> Regex("""\bSyntheticOnlineMetadataSource\b""").containsMatchIn(s.code) }.keys
        )
    }

    @Test
    fun savedAlbumArtworkProvenanceHasTwoOriginsAndSyntheticArtworkStaysInDebugBuilds() {
        // Provenance is made only from a verified preview being saved, or read from its stored
        // format in this app's rows and in backups.
        assertEquals(
            setOf(ALBUM_ARTWORK_PROVENANCE, ALBUM_ARTWORK_ASSIGNER),
            sources.filter { (_, s) -> Regex("""(?<!class )\bSavedAlbumArtworkProvenance\s*\(""").containsMatchIn(s.code) }.keys
        )
        assertEquals(
            setOf("data/AlbumArtworkRepository.kt", "data/backup/AlbumArtworkBackup.kt"),
            sources.filter { (_, s) ->
                Regex("""\bSavedAlbumArtworkProvenanceFormat\s*(\.|::)\s*(decode|encode)\b""").containsMatchIn(s.code)
            }.keys
        )
        // Whether a backup's synthetic artwork is restored, artist pictures and album artwork
        // alike, is decided once, by the build type...
        val policy = Regex("""\bval\s+RESTORES_SYNTHETIC\s*:\s*Boolean\s*=\s*BuildConfig\s*\.\s*DEBUG\s*\n""")
        assertTrue(policy.containsMatchIn(source(SYNTHETIC_ARTWORK_POLICY).code.replace("\r\n", "\n")))
        assertEquals(
            setOf(SYNTHETIC_ARTWORK_POLICY),
            sources.filter { (_, s) -> Regex("""\bval\s+RESTORES_SYNTHETIC\b""").containsMatchIn(s.code) }.keys
        )
        // ...and nothing overrides it: the backup repository only passes on what it was given...
        val override = Regex(
            """\brestoresSynthetic\w*\s*=(?!\s*restoresSyntheticArtwork\b)|""" +
                """\btoBackupRestoreSummary\s*\((?!\s*restoresSyntheticArtwork\s*\))"""
        )
        assertEquals(
            emptySet<String>(),
            sources.filter { (_, s) -> override.containsMatchIn(s.code.replace("AppBackup.toBackupRestoreSummary(", "")) }.keys
        )
        // ...which is the default: the one place that creates it names its arguments, not this one.
        val created = sources.filter { (_, s) -> Regex("""(?<!class )\bBackupRepository\s*\(""").containsMatchIn(s.code) }
        assertEquals(setOf("controller/LibraryController.kt"), created.keys)
        assertFalse(created.values.single().code.contains("restoresSynthetic"))
        // Whether synthetic artwork already stored is displayed is decided the same way, once...
        val presentation = Regex("""\bval\s+PRESENTS_SYNTHETIC\s*:\s*Boolean\s*=\s*BuildConfig\s*\.\s*DEBUG\s*\n""")
        assertTrue(presentation.containsMatchIn(source(SYNTHETIC_ARTWORK_POLICY).code.replace("\r\n", "\n")))
        assertEquals(
            setOf(SYNTHETIC_ARTWORK_POLICY),
            sources.filter { (_, s) -> Regex("""\bval\s+PRESENTS_SYNTHETIC\b""").containsMatchIn(s.code) }.keys
        )
        // ...and nothing overrides it: it is only passed on.
        assertEquals(
            emptySet<String>(),
            sources.filter { (_, s) ->
                Regex("""\bpresentsSynthetic\w*\s*=(?!\s*presentsSynthetic)""").containsMatchIn(s.code)
            }.keys
        )
        // Image files of a backup are written only by the two restores that screen them first.
        assertEquals(
            setOf("data/backup/AlbumArtworkRestore.kt", "data/backup/BackupRepository.kt"),
            sources.filter { (_, s) -> Regex("""\.\s*restoreVariants\s*\(""").containsMatchIn(s.code) }.keys
        )
        // No other build type is debuggable, so BuildConfig.DEBUG is false in all of them.
        val build = listOf(File("app/build.gradle.kts"), File("build.gradle.kts")).first { it.isFile }.readText()
        assertTrue(Regex("""\bisDebuggable\s*=\s*false\b""").containsMatchIn(build))
        assertFalse(Regex("""\bisDebuggable\s*=\s*true\b""").containsMatchIn(build))
    }

    @Test
    fun albumArtworkSessionsReachProvidersOnlyThroughExplicitOperations() {
        val featureSources = sources.filterKeys { path ->
            path.startsWith(ALBUM_ARTWORK_PACKAGE) || path.startsWith(ALBUM_ARTWORK_SEARCH_PACKAGE)
        }
        assertTrue("Expected the album artwork session sources", ALBUM_ARTWORK_SEARCH_CONTROLLER in featureSources)
        // No infrastructure of their own, and no assignment, persistence, backup, embedding,
        // image loading or artist picture code.
        val outOfScope = Regex(
            """\b(OnlineHttpTransport|OnlineHttpConnector|OnlineHttpRequest|OnlineProviderThrottle|OnlineSearchCache|""" +
                """OnlineDownloadStaging|OnlineAccessPolicy|GlobalScope|getInstance|peekInstance|Log|println|printStackTrace|""" +
                """AlbumArtworkRepository|AlbumArtworkAssignment\w*|AlbumArtworkManagement\w*|ArtistPicture\w*|Wikimedia\w*|""" +
                """Commons\w*|VisualAsset\w*|AppDatabase|\w+Dao|Backup\w*|JournaledFileCommit|TagEditorRepository|""" +
                """LibraryController|ContentResolver|contentResolver|Uri|URL|BitmapFactory|ImageRequest|AsyncImage|coil3?)\b"""
        )
        assertEquals(emptySet<String>(), featureSources.filter { (_, s) -> outOfScope.containsMatchIn(s.code) }.keys)
        val clients = Regex("""\b(MusicBrainzClient|CoverArtArchiveClient)\s*\.""")
        assertEquals(setOf(ALBUM_ARTWORK_SOURCE), featureSources.filter { (_, s) -> clients.containsMatchIn(s.code) }.keys)

        val controller = source(ALBUM_ARTWORK_SEARCH_CONTROLLER).code
        // Search, the chosen release's artwork, and the chosen image: three explicit operations.
        assertEquals(3, Regex("""\bmanager\s*\.\s*start\s*\(""").findAll(controller).count())
        assertEquals(3, Regex("""\bmanager\s*\.\s*start\s*\(\s*OnlineFeature\s*\.\s*ALBUM_ARTWORK\b""").findAll(controller).count())
        assertEquals(1, Regex("""\bsource\s*\.\s*searchReleases\s*\(\s*this\b""").findAll(controller).count())
        assertEquals(1, Regex("""\bOnlineAlbumArtworkDiscoverer\s*\.\s*discover\s*\(""").findAll(controller).count())
        assertEquals(1, Regex("""\bOnlineAlbumArtworkPreviews\s*\.\s*acquire\s*\(""").findAll(controller).count())
        assertFalse(Regex("""\bsource\s*(\.|::)\s*(lookupRelease|listArtwork|stageImage)\b""").containsMatchIn(controller))
        // Discovery never downloads, and image bytes are reached only through the verifying downloader.
        assertFalse(Regex("""\b(stageImage|CoverArtDownloader)\b""").containsMatchIn(source(ALBUM_ARTWORK_DISCOVERY).code))
        assertTrue(
            Regex("""\bCoverArtDownloader\s*\.\s*download\s*\([^)]*source::stageImage""")
                .containsMatchIn(source(ALBUM_ARTWORK_PREVIEW).code)
        )
    }

    @Test
    fun onlineAlbumArtworkIsAssignedOnlyFromClaimedPreviewsThroughTheGuardedChange() {
        val assignmentSources = sources.filterKeys { it.startsWith(ALBUM_ARTWORK_ASSIGNMENT_PACKAGE) }
        assertTrue("Expected the album artwork assigner", ALBUM_ARTWORK_ASSIGNER in assignmentSources)
        // No database, backup, library controller, embedding, music file or user-chosen content; no
        // provider, request, download or staging of its own.
        val outOfScope = Regex(
            """\b(AlbumArtworkAssignmentDao|AppDatabase|Backup(Repository|\w*Restore)|LibraryController|JournaledFileCommit|""" +
                """TagEditorRepository|contentResolver|ContentResolver|Uri|URL|VisualAssetStore|BitmapFactory|getInstance|""" +
                """OnlineHttpTransport|OnlineHttpConnector|OnlineAccessPolicy|OnlineDownloadStaging|MusicBrainzClient|""" +
                """CoverArtArchiveClient|CoverArtDownloader|OnlineAlbumArtworkPreviews|OnlineAlbumArtworkDiscoverer|""" +
                """MusicBrainzCoverArtSource|OnlineAlbumArtworkDevelopment|GlobalScope|Log|println)\b|""" +
                """\.\s*(request|stage|stageLocal|stageImage|fetchBytes|selectArtwork|selectRelease|search)\s*\("""
        )
        assertEquals(emptySet<String>(), assignmentSources.filter { (_, s) -> outOfScope.containsMatchIn(s.code) }.keys)
        val assigner = source(ALBUM_ARTWORK_ASSIGNER).code
        assertEquals(1, Regex("""\bmanager\s*\.\s*start\s*\(\s*OnlineFeature\s*\.\s*ALBUM_ARTWORK\b""").findAll(assigner).count())
        assertEquals(1, Regex("""\bsession\s*\.\s*claimPreview\s*\(""").findAll(assigner).count())
        // Written only by the change that manual artwork uses, held to what was reviewed.
        assertEquals(1, Regex("""\bAlbumArtworkChange\s*\.\s*replace\s*\(""").findAll(assigner).count())
        assertTrue(Regex("""\breviewedBaseline\s*=\s*review\s*\.\s*baseline\b""").containsMatchIn(assigner))
        assertFalse(
            "The assigner never writes unguarded",
            Regex("""\brepository\s*\.\s*(upsert|replace\w*|remove\w*|delete\w*)\s*\(""").containsMatchIn(assigner)
        )
        // Only the source this build offers: the fail-closed availability decides, not the preview.
        assertTrue(Regex("""\bavailability\s*\.\s*sourceOrNull\b""").containsMatchIn(assigner))
    }

    @Test
    fun onlineAlbumArtworkIsEmbeddedOnlyFromClaimedPreviewsThroughTheJournaledWriter() {
        val embeddingSources = sources.filterKeys { it.startsWith(ALBUM_ARTWORK_EMBEDDING_PACKAGE) }
        assertTrue("Expected the album artwork embedder", ALBUM_ARTWORK_EMBEDDER in embeddingSources)
        // No saved artwork or provenance, no database, backup, tag or file writing of its own; no
        // provider, request, download or staging of its own.
        val outOfScope = Regex(
            """\b(AlbumArtworkRepository|AlbumArtworkAssignment|AlbumArtworkChange|AlbumArtworkFileAssetStore|""" +
                """SavedAlbumArtworkProvenance\w*|VisualAsset\w*|AppDatabase|\w+Dao|Backup\w*|LibraryController|""" +
                """JournaledFileCommit|ArtworkMetadataFileWriter|TagEditorRepository|MetadataTagIO|jaudiotagger|""" +
                """RandomAccessFile|FileOutputStream|contentResolver|ContentResolver|Uri|URL|BitmapFactory|getInstance|""" +
                """OnlineHttpTransport|OnlineHttpConnector|OnlineAccessPolicy|OnlineDownloadStaging|MusicBrainzClient|""" +
                """CoverArtArchiveClient|CoverArtDownloader|OnlineAlbumArtworkPreviews|OnlineAlbumArtworkDiscoverer|""" +
                """MusicBrainzCoverArtSource|OnlineAlbumArtworkDevelopment|GlobalScope|Log|println)\b|""" +
                """\.\s*(request|stage|stageLocal|stageImage|fetchBytes|selectArtwork|selectRelease|search|writeBytes)\s*\("""
        )
        // The shared embedder, statuses and models follow the same rules, for every source of images.
        val sharedSources = listOf(ARTWORK_EMBEDDER, ARTWORK_EMBEDDING_MODELS, ARTWORK_EMBED_STATUS).associateWith(::source)
        assertEquals(
            emptySet<String>(),
            (embeddingSources + sharedSources).filter { (_, s) -> outOfScope.containsMatchIn(s.code) }.keys
        )
        val embedder = source(ALBUM_ARTWORK_EMBEDDER).code
        assertEquals(1, Regex("""\bmanager\s*\.\s*start\s*\(\s*OnlineFeature\s*\.\s*ALBUM_ARTWORK\b""").findAll(embedder).count())
        assertEquals(1, Regex("""\bsession\s*\.\s*claimPreview\s*\(""").findAll(embedder).count())
        // Images from the device and online ones are written by one call, in the shared embedder.
        val embeds = Regex("""\bfiles\s*\.\s*embed\s*\(""")
        assertEquals(setOf(ARTWORK_EMBEDDER), sources.filter { (_, s) -> embeds.containsMatchIn(s.code) }.keys)
        assertEquals(1, embeds.findAll(source(ARTWORK_EMBEDDER).code).count())
        assertEquals(
            "Each kind of image has its own source, and there are no others",
            setOf(ALBUM_ARTWORK_EMBEDDER, LOCAL_ARTWORK_EMBEDDING),
            sources.filter { (_, s) -> Regex("""\)\s*:\s*AlbumArtworkEmbeddingSource\s*\{""").containsMatchIn(s.code) }.keys
        )
        // Only the source this build offers, and made-up images in debug builds alone.
        assertTrue(Regex("""\bavailability\s*\.\s*sourceOrNull\b""").containsMatchIn(embedder))
        assertTrue(Regex("""\ballowsSynthetic\s*:\s*Boolean\s*=\s*BuildConfig\s*\.\s*DEBUG\b""").containsMatchIn(embedder))
        assertFalse(
            "The host leaves that default alone",
            Regex("""\ballowsSynthetic\b""").containsMatchIn(source(ALBUM_ARTWORK_SEARCH_HOST).code)
        )
        // The metadata editors' repository is the only implementation: there is no second tag writer.
        assertEquals(
            setOf("data/TagEditorRepository.kt"),
            sources.filter { (_, s) -> Regex("""\bobject\s*:\s*FrontArtworkFiles\b|\)\s*:\s*FrontArtworkFiles\s*\{""").containsMatchIn(s.code) }.keys
        )
        // Back covers are edited only within the journaled artwork writer's commit.
        assertEquals(
            setOf("data/ArtworkMetadataFileWriter.kt"),
            sources.filter { (_, s) -> Regex("""\bEmbeddedBackArtworkEditor\s*\.\s*apply\s*\(""").containsMatchIn(s.code) }.keys
        )
    }

    @Test
    fun imagesFromTheDeviceAreEmbeddedWithoutAnyOnlineFeatureInEveryBuild() {
        val local = sources.filterKeys { it.startsWith(ARTWORK_EMBEDDING_PACKAGE) }
        assertTrue("Expected the local embedding", LOCAL_ARTWORK_EMBEDDING in local && LOCAL_ARTWORK_IMAGES in local)
        assertEquals(
            "Only the byte checks of images are shared with online code",
            setOf("images"),
            Regex("""\bio\.github\.rsgarrido\.sazanami\.online\.(\w+)""").findAll(source(LOCAL_ARTWORK_IMAGES).code)
                .map { it.groupValues[1] }.toSet()
        )
        // No consent, build type or availability decides about it; it saves nothing in the app,
        // copies nothing to storage and asks for nothing.
        val outOfScope = Regex(
            """\b(BuildConfig|OnlineAccessPolicy|OnlineOperationManager|OnlineFeature|OnlineAuthorization\w*|""" +
                """AlbumArtworkRepository|AlbumArtworkAssignment|AlbumArtworkChange|AlbumArtworkFileAssetStore|AppDatabase|""" +
                """\w+Dao|Backup\w*|LibraryController|JournaledFileCommit|ArtworkMetadataFileWriter|TagEditorRepository|""" +
                """MetadataTagIO|jaudiotagger|FileOutputStream|openOutputStream|createTempFile|cacheDir|filesDir|""" +
                """GlobalScope|Log|println)\b"""
        )
        assertEquals(emptySet<String>(), local.filter { (_, s) -> outOfScope.containsMatchIn(s.code) }.keys)
        assertEquals(
            setOf("viewmodel/MusicViewModel.kt"),
            sources.filter { (_, s) -> Regex("""\bLocalAlbumArtworkEmbedding\s*\.\s*forApplication\b""").containsMatchIn(s.code) }.keys
        )
    }

    @Test
    fun coverArtRequestsAreBuiltDownloadedAndVerifiedOnlyInTheirPackage() {
        val coverSources = sources.filterKeys { it.startsWith(COVER_ART_PACKAGE) }
        listOf(COVER_ART_PROVIDER, COVER_ART_REQUESTS, COVER_ART_CLIENT, COVER_ART_DOWNLOAD).forEach { path ->
            assertTrue("Expected $path to be found", path in coverSources)
        }
        // No assignment, persistence, backup, embedding, image loading or artist picture code.
        val outOfScope = Regex(
            """\b(AlbumArtwork\w*|ArtistPicture\w*|Wikimedia\w*|Commons\w*|VisualAsset\w*|AppDatabase|\w+Dao|Backup\w*|""" +
                """JournaledFileCommit|TagEditorRepository|LibraryController|ContentResolver|contentResolver|Uri|""" +
                """BitmapFactory|ImageRequest|AsyncImage|coil3?)\b"""
        )
        assertEquals(emptySet<String>(), coverSources.filter { (_, s) -> outOfScope.containsMatchIn(s.code) }.keys)
        // Requests come only from the builder, so an address in a response can never become one.
        assertEquals(
            setOf(COVER_ART_REQUESTS),
            coverSources.filter { (_, s) -> Regex("""\bOnlineHttpRequest\s*\(""").containsMatchIn(s.code) }.keys
        )
        val downloader = source(COVER_ART_DOWNLOAD).code
        assertTrue(Regex("""\bOnlineImageInspector\s*\.\s*inspect\s*\(""").containsMatchIn(downloader))
        // The Internet Archive is named once, as an exact host; its terms are opened only in the user's browser.
        val archive = sources.flatMap { (path, s) -> s.strings.filter { it.contains("archive.org") }.map { path to it } }
            .filterNot { it == "ui/settings/SettingsExternalLinks.kt" to "https://archive.org/about/terms.php" }
        assertEquals(setOf(COVER_ART_PROVIDER to "coverartarchive.org", COVER_ART_PROVIDER to "archive.org"), archive.toSet())
        assertEquals(2, archive.size)
    }

    @Test
    fun releaseDiscoveryAndImageInspectionStayNeutral() {
        val artistSpecific = Regex("""\b(ArtistPicture\w*|Commons\w*|Wikimedia\w*|Wikidata\w*|VisualAssetStore)\b""")
        listOf(IMAGE_INSPECTOR, MUSICBRAINZ_RELEASE_PARSER, MUSICBRAINZ_RELEASE_MODELS).forEach { path ->
            assertFalse("$path must not know artist pictures", artistSpecific.containsMatchIn(source(path).code))
        }
        // Artist pictures are still verified by the shared checks, not by a copy of them.
        assertTrue(
            Regex("""\bOnlineImageInspector\s*\.\s*inspect\s*\(""")
                .containsMatchIn(source("online/artistpictures/ArtistPictureImageInspector.kt").code)
        )
    }

    @Test
    fun artistSearchNeverLooksUpPicturesForItsResults() {
        // Searching yields text-only candidates: the search path names no Wikimedia call, and the
        // only Wikimedia calls are made for explicitly chosen artists through their own methods.
        val sourceCode = source(ARTIST_PICTURE_SOURCE).code
        val search = Regex("""override\s+suspend\s+fun\s+searchArtists\b[^}]*\}""").find(sourceCode)?.value
            ?: error("Expected searchArtists in $ARTIST_PICTURE_SOURCE")
        assertFalse(Regex("""\bWikimediaClient\b|\bimageInfo\b|\bimageFiles\b""").containsMatchIn(search))
        assertFalse(
            "MusicBrainz parsing never refers to pictures",
            Regex("""\b(CommonsThumbnail|CommonsImageInfo|WikimediaClient|WikimediaRequests)\b""")
                .containsMatchIn(source("online/musicbrainz/MusicBrainzResponseParser.kt").code)
        )
    }

    @Test
    fun onlineArtistPicturesAreStagedVerifiedAndImportedButNeverAssigned() {
        val pictureSources = sources.filterKeys { it.startsWith(ARTIST_PICTURES_PACKAGE) }
        listOf(ARTIST_PICTURE_DISCOVERY, ARTIST_PICTURE_DOWNLOAD, ARTIST_PICTURE_IMPORT, ARTIST_PICTURE_LICENSE).forEach { path ->
            assertTrue("Expected $path to be found", path in pictureSources)
        }
        // Assignments are made only by the assigner in its own package; the database and backups
        // are never reached, and user-chosen content (content URIs, the manual picker) is never
        // read by online code.
        val outOfScope = Regex(
            """\b(ArtistPictureRepository|ArtistPictureAssignment|ArtistPictureDao|ArtistPictureAssignmentDao|AppDatabase|""" +
                """SazanamiDatabase|BackupRepository|LibraryController|contentResolver|ContentResolver|Uri)\b"""
        )
        assertEquals(emptySet<String>(), pictureSources.filter { (_, source) -> outOfScope.containsMatchIn(source.code) }.keys)
        // Of artist pictures, only the importer uses the visual asset store, through its file entry
        // point. The two album artwork files are held to their own, narrower uses of it in
        // albumArtworkReachesTheVisualAssetStoreOnlyThroughItsGuardedAssigner.
        val storeUsers = sources.filter { (path, source) ->
            path.startsWith("online/") && Regex("""\bVisualAssetStore\b""").containsMatchIn(source.code)
        }.keys
        assertEquals(setOf(ARTIST_PICTURE_IMPORT, ALBUM_ARTWORK_SEARCH_HOST, ALBUM_ARTWORK_IMAGE_DECODER), storeUsers)
        val importer = source(ARTIST_PICTURE_IMPORT).code
        assertTrue(Regex("""\bstore\s*\.\s*importFile\s*\(""").containsMatchIn(importer))
        assertFalse(Regex("""\.\s*import\s*\(""").containsMatchIn(importer))
        // Downloads are made by the Wikimedia and Cover Art Archive clients alone, into the
        // operation's staging.
        val stagers = sources.filter { (_, source) -> Regex("""\.\s*stage\s*\(""").containsMatchIn(source.code) }.keys
        assertEquals(setOf(WIKIMEDIA_CLIENT, COVER_ART_CLIENT), stagers)
        // Locally produced staging is for the debug build's synthetic source only.
        val localStagers = sources.filter { (path, source) ->
            path != "online/OnlineOperationManager.kt" && Regex("""\bstageLocal\s*\(""").containsMatchIn(source.code)
        }.keys
        assertEquals(emptySet<String>(), localStagers)
        assertTrue(Regex("""\bstageLocal\s*\(""").containsMatchIn(buildTypeSource("debug", ARTIST_PICTURES_DEVELOPMENT_HOOK).code))
        // Every downloaded file is verified by its bytes before it can be imported.
        assertTrue(
            Regex("""\bArtistPictureImageInspector\s*\.\s*inspect\s*\(""").containsMatchIn(source(ARTIST_PICTURE_DOWNLOAD).code)
        )
    }

    @Test
    fun albumArtworkReachesTheVisualAssetStoreOnlyThroughItsGuardedAssigner() {
        fun uses(path: String): List<String> {
            val body = source(path).code.lines().filterNot { it.startsWith("import ") }.joinToString("\n")
            return Regex("""\bVisualAssetStore\b(\s*\.\s*\w+)?""").findAll(body).map { it.value.filterNot(Char::isWhitespace) }.toList()
        }
        // The composition point creates the store once, only to hand its album artwork namespace to the assigner.
        val host = source(ALBUM_ARTWORK_SEARCH_HOST).code
        assertEquals(listOf("VisualAssetStore"), uses(ALBUM_ARTWORK_SEARCH_HOST))
        assertTrue(
            Regex("""\bassets\s*=\s*VisualAlbumArtworkAssetStore\s*\(\s*VisualAssetStore\s*\(\s*appContext\s*\)\s*\)""")
                .containsMatchIn(host)
        )
        // The preview decoder only turns a bitmap in memory with the store's own orientation
        // helpers, so that it looks like the stored copy will. It never has a store.
        assertEquals(
            setOf("VisualAssetStore.applyOrientation", "VisualAssetStore.readExifOrientation"),
            uses(ALBUM_ARTWORK_IMAGE_DECODER).toSet()
        )
        // Neither stores or deletes anything, and no other online code is given the namespace.
        val changes = Regex("""\.\s*(import|importFile|restoreVariants|delete)\s*\(""")
        listOf(ALBUM_ARTWORK_SEARCH_HOST, ALBUM_ARTWORK_IMAGE_DECODER).forEach { path ->
            assertFalse("$path must not change stored images", changes.containsMatchIn(source(path).code))
        }
        val onlineSources = sources.filterKeys { it.startsWith("online/") }
        assertEquals(
            setOf(ALBUM_ARTWORK_SEARCH_HOST),
            onlineSources.filter { (_, s) -> Regex("""\bVisualAlbumArtworkAssetStore\b""").containsMatchIn(s.code) }.keys
        )
        // Online images are stored by the artist picture importer and the album artwork assigner alone.
        assertEquals(
            setOf(ARTIST_PICTURE_IMPORT, ALBUM_ARTWORK_ASSIGNER),
            onlineSources.filter { (_, s) -> Regex("""\.\s*(importFile|restoreVariants)\s*\(""").containsMatchIn(s.code) }.keys
        )
    }

    @Test
    fun onlineArtistPicturesAreAssignedOnlyThroughTheGuardedCommit() {
        val assignmentSources = sources.filterKeys { it.startsWith(ARTIST_PICTURE_ASSIGNMENT_PACKAGE) }
        assertEquals(setOf(ARTIST_PICTURE_ASSIGNER), assignmentSources.keys)
        val assigner = source(ARTIST_PICTURE_ASSIGNER).code
        // No database, backup, library controller or user-chosen content; no networking of its own.
        assertFalse(
            Regex(
                """\b(ArtistPictureAssignmentDao|AppDatabase|SazanamiDatabase|BackupRepository|LibraryController|""" +
                    """contentResolver|ContentResolver|Uri|VisualAssetStore|OnlineHttpTransport|OnlineHttpConnector|""" +
                    """OnlineAccessPolicy|MusicBrainzClient|WikimediaClient|GlobalScope)\b|\.\s*(request|stage|fetchBytes)\s*\("""
            ).containsMatchIn(assigner)
        )
        // Pictures are downloaded and verified by the downloader and stored by the importer, inside
        // an operation the manager authorizes.
        assertTrue(Regex("""\bmanager\s*\.\s*start\s*\(\s*OnlineFeature\s*\.\s*ARTIST_PICTURES\b""").containsMatchIn(assigner))
        assertTrue(Regex("""\bArtistPictureDownloader\s*\.\s*download\s*\(""").containsMatchIn(assigner))
        assertTrue(Regex("""\bArtistPictureImporter\s*\.\s*import\s*\(""").containsMatchIn(assigner))
        // Assignments are written only through the repository's guarded commit.
        assertTrue(Regex("""\brepository\s*\.\s*replaceIfUnchanged\s*\(""").containsMatchIn(assigner))
        assertFalse(
            "The assigner never writes unguarded",
            Regex("""\b(repository|assignments)\s*\.\s*(upsert|replace|replaceAll|delete|remove)\s*\(""").containsMatchIn(assigner)
        )
        // Composed only by the artist picture search composition point and used only by its session.
        assertEquals(
            setOf(ARTIST_PICTURE_SEARCH_HOST, ARTIST_PICTURE_SEARCH_CONTROLLER),
            sources.filter { (path, source) ->
                path != ARTIST_PICTURE_ASSIGNER && Regex("""\bOnlineArtistPictureAssigner\b""").containsMatchIn(source.code)
            }.keys
        )
        assertEquals(1, Regex("""\bOnlineArtistPictureAssigner\s*\(""").findAll(source(ARTIST_PICTURE_SEARCH_HOST).code).count())
    }

    @Test
    fun artistPictureSearchSessionsReachProvidersOnlyThroughExplicitOperations() {
        val sessionSources = sources.filterKeys { it.startsWith(ARTIST_PICTURE_SEARCH_PACKAGE) }
        assertTrue("Expected the artist picture session sources", ARTIST_PICTURE_SEARCH_CONTROLLER in sessionSources)
        // Sessions orchestrate explicit operations only: no transport, throttle, cache, staging,
        // policy, shared instances, database, backups or logs of their own.
        val bypass = Regex(
            """\b(OnlineHttpTransport|OnlineHttpConnector|OnlineProviderThrottle|OnlineSearchCache|""" +
                """OnlineDownloadStaging|OnlineAccessPolicy|GlobalScope|getInstance|peekInstance|MusicBrainzClient|""" +
                """WikimediaClient|ArtistPictureRepository|ArtistPictureAssignmentDao|AppDatabase|BackupRepository|""" +
                """LibraryController|VisualAssetStore|contentResolver|Log|println|printStackTrace)\b"""
        )
        assertEquals(emptySet<String>(), sessionSources.filter { (_, source) -> bypass.containsMatchIn(source.code) }.keys)
        val controller = source(ARTIST_PICTURE_SEARCH_CONTROLLER).code
        // Search, discovery for the chosen artist, and the preview download: three explicit
        // operations for the artist pictures feature, and nothing else reaches the source.
        assertEquals(3, Regex("""\bmanager\s*\.\s*start\s*\(\s*OnlineFeature\s*\.\s*ARTIST_PICTURES\b""").findAll(controller).count())
        assertEquals(1, Regex("""\bsource\s*\.\s*searchArtists\s*\(\s*this\b""").findAll(controller).count())
        assertEquals(1, Regex("""\bArtistPictureDiscoverer\s*\.\s*discover\s*\(""").findAll(controller).count())
        assertEquals(1, Regex("""\bArtistPictureDownloader\s*\.\s*download\s*\(""").findAll(controller).count())
        assertFalse(Regex("""\bsource\s*\.\s*(artistDetails|imageFiles|downloadThumbnail)\s*\(""").containsMatchIn(controller))
        // Saving goes through the guarded assigner only.
        assertTrue(Regex("""\bassigner\s*\.\s*assign\s*\(""").containsMatchIn(controller))
        assertTrue(Regex("""\bassigner\s*\.\s*confirm\s*\(""").containsMatchIn(controller))
    }

    @Test
    fun theArtistPictureSearchCompositionPointCreatesOnlineInfrastructureOnlyOnExplicitOpen() {
        val host = source(ARTIST_PICTURE_SEARCH_HOST).code
        val factory = Regex("""createController\s*=\s*\{[^}]*OnlineOperationManager\s*\.\s*getInstance""")
        assertTrue(factory.containsMatchIn(host))
        assertEquals(1, Regex("""\bOnlineOperationManager\s*\.\s*getInstance\b""").findAll(host).count())
        assertTrue(Regex("""policy\s*=\s*\{\s*OnlineAccessPolicy\s*\.\s*getInstance""").containsMatchIn(host))
        val composers = sources.filter { (_, s) ->
            Regex("""\bOnlineArtistPictureSearchHost\s*\.\s*forApplication\b""").containsMatchIn(s.code)
        }.keys
        assertEquals(setOf("viewmodel/MusicViewModel.kt"), composers)
        // The folder artwork token is local metadata only.
        val token = source("data/ArtistFolderArtworkToken.kt").code
        assertFalse(Regex("""\bio\.github\.rsgarrido\.sazanami\.online\b|\bopenInputStream\b""").containsMatchIn(token))
    }

    @Test
    fun onlineArtistPicturesStayReleaseBlockedAndSyntheticResultsStayInDebugBuilds() {
        assertTrue(Regex("""\bPROVIDER_APPROVED_FOR_RELEASE\s*=\s*false\b""").containsMatchIn(source(ARTIST_PICTURE_SOURCE).code))
        listOf("release", "benchmark").forEach { buildType ->
            val hook = buildTypeSource(buildType, ARTIST_PICTURES_DEVELOPMENT_HOOK)
            assertTrue("$buildType must declare no development source",
                Regex("""\bval\s+source\s*:\s*OnlineArtistPictureSource\?\s*=\s*null\b""").containsMatchIn(hook.code))
            assertFalse("$buildType must not contain synthetic results", Regex("""\bSynthetic\w*""").containsMatchIn(hook.code))
        }
        val debug = buildTypeSource("debug", ARTIST_PICTURES_DEVELOPMENT_HOOK)
        assertTrue(
            Regex("""\bval\s+source\s*:\s*OnlineArtistPictureSource\?\s*=\s*SyntheticOnlineArtistPictureSource\b""").containsMatchIn(debug.code)
        )
        // Synthetic results are made up locally: no request, transport or client of any kind.
        val networking = Regex(
            """\b(MusicBrainzClient|WikimediaClient|MusicBrainzRequests|WikimediaRequests|OnlineHttpTransport|""" +
                """OnlineHttpConnector|OnlineOperationManager|OnlineAccessPolicy|HttpsURLConnection|HttpURLConnection|""" +
                """URLConnection|Socket|okhttp3|OkHttp\w*|GlobalScope)\b|\.\s*(request|stage|fetchBytes)\s*\("""
        )
        assertFalse(networking.containsMatchIn(debug.code))
        assertTrue(debug.strings.none { Regex("""(?i)\b(https?|wss?|ftp)://""").containsMatchIn(it) })
        assertEquals(
            emptySet<String>(),
            sources.filter { (_, s) -> Regex("""\bSyntheticOnlineArtistPictureSource\b""").containsMatchIn(s.code) }.keys
        )
    }

    @Test
    fun lyricsProvidersReachTheNetworkOnlyThroughAuthorizedOperations() {
        val lyricsSources = sources.filterKeys { it.startsWith("online/lyrics/") }
        assertTrue("Expected the lyrics provider sources to be found", LRCLIB_PROVIDER in lyricsSources)
        // Requests go through OnlineOperationScope, which holds the feature's ticket and uses the
        // shared throttle and transport. Nothing here starts work, keeps its own client or logs.
        val bypass = Regex(
            """\b(OnlineHttpTransport|OnlineHttpConnector|OnlineProviderThrottle|OnlineSearchCache|""" +
                """OnlineDownloadStaging|OnlineOperationManager|OnlineAccessPolicy|CoroutineScope|GlobalScope|""" +
                """launch|async|Log|println|printStackTrace)\b"""
        )
        val violations = lyricsSources.filter { (_, source) -> bypass.containsMatchIn(source.code) }.keys
        assertEquals(emptySet<String>(), violations)
        assertTrue(
            "Provider requests require an operation scope",
            Regex("""\bscope\s*:\s*OnlineOperationScope\b""").findAll(source("online/lyrics/LrclibClient.kt").code).count() == 2
        )
    }

    @Test
    fun lyricsSearchSessionsReachProvidersOnlyThroughExplicitOperations() {
        val sessionSources = sources.filterKeys { it.startsWith(LYRICS_SEARCH_PACKAGE) }
        assertTrue("Expected the lyrics search session sources to be found", LYRICS_SEARCH_CONTROLLER in sessionSources)
        // Sessions orchestrate explicit operations only: no transport, throttle, cache, staging or
        // policy of their own, no shared instances (so nothing composes them at startup) and no logs.
        val bypass = Regex(
            """\b(OnlineHttpTransport|OnlineHttpConnector|OnlineProviderThrottle|OnlineSearchCache|""" +
                """OnlineDownloadStaging|OnlineAccessPolicy|GlobalScope|getInstance|peekInstance|""" +
                """Log|println|printStackTrace)\b"""
        )
        assertEquals(emptySet<String>(), sessionSources.filter { (_, source) -> bypass.containsMatchIn(source.code) }.keys)
        val controller = source(LYRICS_SEARCH_CONTROLLER).code
        // Every provider call runs inside an operation the manager started for the lyrics feature.
        assertEquals(1, Regex("""\bmanager\s*\.\s*start\s*\(\s*OnlineFeature\s*\.\s*LYRICS\b""").findAll(controller).count())
        assertEquals(2, Regex("""\bsource\s*\.\s*(lookup|search)\s*\(\s*operation\b""").findAll(controller).count())
        // The only real provider source forwards its operation scope to the LRCLIB client.
        val lrclibSource = source(LYRICS_SOURCE).code
        assertEquals(2, Regex("""\bLrclibClient\s*\.\s*(lookup|search)\s*\(\s*operation\b""").findAll(lrclibSource).count())
        val providerCalls = sessionSources.values.sumOf { Regex("""\bLrclibClient\s*\.""").findAll(it.code).count() }
        assertEquals("Provider calls belong to the LRCLIB source only", 2, providerCalls)
    }

    @Test
    fun onlineLyricsStayReleaseBlockedAndSyntheticResultsStayInDebugBuilds() {
        // The real provider is not offered in any build until its public-release checkpoint is resolved.
        assertTrue(Regex("""\bPROVIDER_APPROVED_FOR_RELEASE\s*=\s*false\b""").containsMatchIn(source(LYRICS_SOURCE).code))
        // Non-debug build types declare no development source; only the debug one is synthetic.
        listOf("release", "benchmark").forEach { buildType ->
            val hook = buildTypeSource(buildType, DEVELOPMENT_HOOK)
            assertTrue("$buildType must declare no development source",
                Regex("""\bval\s+source\s*:\s*OnlineLyricsSource\?\s*=\s*null\b""").containsMatchIn(hook.code))
            assertFalse("$buildType must not contain synthetic results", Regex("""\bSynthetic\w*""").containsMatchIn(hook.code))
        }
        val debug = buildTypeSource("debug", DEVELOPMENT_HOOK)
        assertTrue(Regex("""\bval\s+source\s*:\s*OnlineLyricsSource\?\s*=\s*SyntheticOnlineLyricsSource\b""").containsMatchIn(debug.code))
        // Synthetic results are made up locally: no request, transport or client of any kind.
        val networking = Regex(
            """\b(LrclibClient|OnlineHttpTransport|OnlineHttpConnector|OnlineOperationManager|OnlineAccessPolicy|""" +
                """HttpsURLConnection|HttpURLConnection|URLConnection|Socket|okhttp3|OkHttp\w*|GlobalScope)\b|\bscope\s*\.\s*request\b"""
        )
        assertFalse(networking.containsMatchIn(debug.code))
        assertTrue(debug.strings.none { Regex("""(?i)\b(https?|wss?|ftp)://""").containsMatchIn(it) })
        // Main code never names the synthetic source: it is reached only through the build-type hook.
        assertEquals(emptySet<String>(), sources.filter { (_, s) -> Regex("""\bSyntheticOnlineLyricsSource\b""").containsMatchIn(s.code) }.keys)
    }

    @Test
    fun theLyricsSearchCompositionPointCreatesOnlineInfrastructureOnlyOnExplicitOpen() {
        val host = source(LYRICS_SEARCH_HOST).code
        // The manager is obtained only inside the controller factory, which runs when a search is opened.
        val factory = Regex("""createController\s*=\s*\{[^}]*OnlineOperationManager\s*\.\s*getInstance""")
        assertTrue(factory.containsMatchIn(host))
        assertEquals(1, Regex("""\bOnlineOperationManager\s*\.\s*getInstance\b""").findAll(host).count())
        // The consent policy is read lazily, never at construction.
        assertTrue(Regex("""policy\s*=\s*\{\s*OnlineAccessPolicy\s*\.\s*getInstance""").containsMatchIn(host))
        // The ViewModel composes the host; startup and playback code do not.
        assertTrue(Regex("""\bOnlineLyricsSearchHost\s*\.\s*forApplication\s*\(""").containsMatchIn(source("viewmodel/MusicViewModel.kt").code))
        val composers = sources.filter { (_, s) -> Regex("""\bOnlineLyricsSearchHost\s*\.\s*forApplication\b""").containsMatchIn(s.code) }.keys
        assertEquals(setOf("viewmodel/MusicViewModel.kt"), composers)
    }

    @Test
    fun theLocalOnlyImageLoaderRejectsCallsInsteadOfCreatingAClient() {
        val loader = source("localonly/LocalOnlyImageLoader.kt").code
        assertFalse("A real OkHttp client must never be built", Regex("""\bOkHttpClient\b""").containsMatchIn(loader))
        assertTrue(Regex("""\.callFactory\s*\(""").containsMatchIn(loader))
    }

    @Test
    fun onlyExplicitEntryPointsDependOnTheOnlinePackage() {
        val dependents = sources.filter { (path, source) ->
            !onlinePackage(path) && Regex("""\bio\.github\.rsgarrido\.sazanami\.online\b""").containsMatchIn(source.code)
        }.keys
        assertEquals(emptySet<String>(), dependents - onlineDependents)
        listOf(
            "SazanamiApplication.kt",
            "MainActivity.kt",
            "player/PlaybackService.kt",
            "lyrics/LyricsPlaybackController.kt",
            "lyrics/DefaultLocalLyricsRepository.kt",
            // Lyrics display and editing reach online search only through the dedicated UI file.
            "ui/lyrics/LyricsScreen.kt",
            "lyrics/LyricsEditorController.kt",
            "ui/MusicRoute.kt",
            // The library song menu reaches online search only through the dedicated UI file.
            "ui/library/SongList.kt",
            "ui/library/AlbumDetailScreen.kt",
            "ui/library/LibraryGridViews.kt",
            // The artist page and picture display reach online search only through the dedicated
            // UI files; the folder artwork token and backup messages are local.
            "ui/library/ArtistDetailScreen.kt",
            "ui/library/ArtistPicture.kt",
            "ui/library/ArtistListScreen.kt",
            "data/ArtistFolderArtworkToken.kt",
            "ui/settings/BackupPresentation.kt",
            // Playback-file coordination, journaled lyrics and artwork writes, and their recovery
            // (its controller, platform access and dialog) are local file safety only: recovery
            // is composed and offered without any online feature.
            "data/PlaybackFileUsage.kt",
            "data/JournaledFileCommit.kt",
            "data/EmbeddedLyricsFileWriter.kt",
            "data/ArtworkMetadataFileWriter.kt",
            "data/UneditedMetadataCheck.kt",
            "data/Id3Comments.kt",
            "data/WavMetadataWriter.kt",
            "data/IffFileRebuilder.kt",
            "data/Id3Fields.kt",
            "data/Id3FileWriter.kt",
            "data/Id3Preservation.kt",
            "data/Id3StoredTag.kt",
            "data/Id3TagEdit.kt",
            "data/StoredId3v1Tag.kt",
            "data/FlacFileWriter.kt",
            "data/OggVorbisFileWriter.kt",
            "data/VorbisCommentEdit.kt",
            "data/VorbisPreservation.kt",
            "data/DetectedAudioContainer.kt",
            "data/Mp4FileWriter.kt",
            "data/Mp4ItemEdit.kt",
            "data/Mp4Preservation.kt",
            "data/FrontArtworkFiles.kt",
            "data/AudioFileBaseline.kt",
            "data/ReviewedTextFiles.kt",
            "data/StoredMetadataText.kt",
            // Reads what a file holds, for whoever compares something with it.
            EMBEDDED_METADATA_REVIEW,
            // What finishes and publishes metadata writes, whichever interface they were started from.
            "controller/MetadataEdits.kt",
            "data/SettledWritePublisher.kt",
            "data/StoredLibraryRefresh.kt",
            "data/MetadataWriteTimings.kt",
            "data/BatchMetadataOperationController.kt",
            "data/BatchMetadataPlatformServices.kt",
            "data/BatchMetadataSlot.kt",
            // The local metadata editors, which outlive a screen, and what they keep of an edit.
            "ui/tageditor/SongTagEditorController.kt",
            "ui/tageditor/BatchMetadataEditorController.kt",
            "ui/tageditor/SavedEditorDrafts.kt",
            "ui/tageditor/EditorRetention.kt",
            "ui/tageditor/TagEditorActions.kt",
            "ui/tageditor/TagEditorScreen.kt",
            "ui/MusicMetadataPresentation.kt",
            "ui/MusicScreen.kt",
            "data/EmbeddedBackArtworkEditor.kt",
            "data/EmbeddedPictureSafeguard.kt",
            "data/EmbeddedLyricsRecovery.kt",
            "data/TagEditorRepository.kt",
            "recovery/FileWriteRecovery.kt",
            "ui/recovery/FileWriteRecoveryDialog.kt",
            // Saved artist pictures and their provenance, and their backups, are local data.
            "data/ArtistPictureRepository.kt",
            "data/SavedArtistPictureProvenance.kt",
            "data/backup/BackupRepository.kt",
            "data/backup/ArtistPictureProvenanceBackup.kt",
            // So are saved album artwork, its provenance and their backups.
            "data/AlbumArtworkRepository.kt",
            "data/SavedAlbumArtworkProvenance.kt",
            "data/backup/AlbumArtworkBackup.kt",
            "data/backup/AlbumArtworkRestore.kt",
            // Artwork management and its info work without online access; the album page only opens them.
            ALBUM_ARTWORK_MANAGEMENT,
            "ui/library/AlbumArtworkInfo.kt",
            "ui/library/AlbumDetailScreen.kt",
            // Embedding artwork from the device, and what it shares with online images.
            ARTWORK_EMBEDDER,
            ARTWORK_EMBEDDING_MODELS,
            ARTWORK_EMBED_STATUS,
            LOCAL_ARTWORK_EMBEDDING,
            "data/BatchMetadataOwnWrites.kt",
            "ui/library/AlbumArtworkEmbeddingUi.kt",
            "ui/library/AlbumArtworkEmbeddingPresentation.kt",
            "ui/library/AlbumBackCoverEmbeddingCard.kt",
            "ui/tageditor/BatchMetadataEditorScreen.kt",
            "localonly/PlaybackFileTrackingMediaSourceFactory.kt",
            "localonly/LocalOnlyDataSource.kt"
        ).forEach { path ->
            assertTrue("Expected $path to exist", path in sources)
            assertFalse("$path must not depend on online code", path in dependents)
        }
        // The recovery interface and its controller are local: no request, transport or manager.
        val networking = Regex(
            """\b(LrclibClient|OnlineHttpTransport|OnlineHttpConnector|OnlineOperationManager|OnlineAccessPolicy|""" +
                """HttpsURLConnection|HttpURLConnection|URLConnection|Socket|okhttp3|OkHttp\w*)\b"""
        )
        listOf(
            "ui/recovery/FileWriteRecoveryDialog.kt",
            "recovery/FileWriteRecovery.kt",
            ARTIST_PICTURE_SEARCH_SCREEN,
            ARTIST_PICTURE_SEARCH_PRESENTATION,
            ARTIST_PICTURE_INFO,
            ALBUM_ARTWORK_SEARCH_SCREEN,
            ALBUM_ARTWORK_SEARCH_PRESENTATION,
            METADATA_SEARCH_SCREEN,
            METADATA_SEARCH_PRESENTATION,
            METADATA_BATCH_SCREEN,
            METADATA_BATCH_GROUP_PANE,
            METADATA_BATCH_REVIEW_PANE,
            METADATA_BATCH_PRESENTATION
        ).forEach { path ->
            assertFalse("$path must stay local", networking.containsMatchIn(source(path).code))
        }
    }

    @Test
    fun onlineWorkIsNeverScheduledInTheBackground() {
        val scheduling = Regex(
            """\b(Worker|CoroutineWorker|ListenableWorker|WorkManager|WorkRequest|OneTimeWorkRequestBuilder|""" +
                """PeriodicWorkRequestBuilder|JobScheduler|AlarmManager|BroadcastReceiver|Service)\b"""
        )
        val violations = sources.filter { (path, source) -> onlinePackage(path) && scheduling.containsMatchIn(source.code) }
        assertEquals(emptySet<String>(), violations.keys)
    }

    @Test
    fun webAddressesAppearOnlyAsExternalBrowserLinksOrReportText() {
        val webAddress = Regex("""(?i)\b(https?|wss?|ftp)://""")
        val withAddresses = sources.filter { (_, source) -> source.strings.any(webAddress::containsMatchIn) }.keys
        assertEquals(
            setOf(
                // Opened in the user's browser.
                "ui/settings/SettingsExternalLinks.kt",
                // License provenance text in a copied verification report; never fetched.
                "player/bitperfect/flac/FlacVerificationReport.kt",
                // The approved LRCLIB endpoint base, also its attribution link.
                LRCLIB_PROVIDER,
                // The approved artist-picture endpoint bases.
                MUSICBRAINZ_PROVIDER,
                WIKIMEDIA_PROVIDER,
                // The Cover Art Archive endpoint base; not approved for any release.
                COVER_ART_PROVIDER,
                // Base of the license deed links derived for accepted pictures; never fetched.
                ARTIST_PICTURE_LICENSE
            ),
            withAddresses
        )
        assertEquals(
            "Only the fixed LRCLIB base address may appear in its descriptor",
            listOf("https://${'$'}HOST"),
            source(LRCLIB_PROVIDER).strings.filter(webAddress::containsMatchIn)
        )
        assertEquals(
            "Only the fixed MusicBrainz base address may appear in its descriptor",
            listOf("https://${'$'}HOST"),
            source(MUSICBRAINZ_PROVIDER).strings.filter(webAddress::containsMatchIn)
        )
        assertEquals(
            "Only the fixed Wikidata and Commons API base addresses may appear in their descriptor",
            listOf("https://${'$'}WIKIDATA_HOST", "https://${'$'}COMMONS_HOST"),
            source(WIKIMEDIA_PROVIDER).strings.filter(webAddress::containsMatchIn)
        )
        assertEquals(
            "Only the fixed Cover Art Archive base address may appear in its descriptor",
            listOf("https://${'$'}HOST"),
            source(COVER_ART_PROVIDER).strings.filter(webAddress::containsMatchIn)
        )
        assertEquals(
            "Only the fixed Creative Commons base address may appear in the license policy",
            listOf("https://${'$'}CREATIVE_COMMONS_HOST"),
            source(ARTIST_PICTURE_LICENSE).strings.filter(webAddress::containsMatchIn)
        )
        // Those links are handed to the user's browser, never fetched by the app.
        assertTrue(source("ui/settings/SettingsExternalLinks.kt").code.contains("Intent.ACTION_VIEW"))
    }

    @Test
    fun playbackAndArtworkRemainLocalOnly() {
        assertTrue(
            Regex("""override\s+fun\s+newImageLoader\s*\(\s*\)\s*:\s*ImageLoader\s*=\s*newLocalOnlyImageLoader\s*\(""")
                .containsMatchIn(source("SazanamiApplication.kt").code)
        )
        val players = sources.filter { (_, source) -> Regex("""\bExoPlayer\s*\.\s*Builder\s*\(""").containsMatchIn(source.code) }
        assertTrue("Expected the app's players to be found", players.isNotEmpty())
        players.forEach { (path, source) ->
            val builders = Regex("""\bExoPlayer\s*\.\s*Builder\s*\(""").findAll(source.code).count()
            // The playback-file tracking wrapper is the only wrapper allowed around the local factory.
            val localFactories = Regex(
                """\.setMediaSourceFactory\s*\(\s*(PlaybackFileTrackingMediaSourceFactory\s*\(\s*)?""" +
                    """(localOnlyMediaSourceFactory\s*\(|\w+(\.\w+)*\s*\(\s*LocalOnlyDataSource\.Factory\s*\()"""
            ).findAll(source.code).count()
            assertEquals("Every player in $path must read through a local-only data source", builders, localFactories)
        }
        // That wrapper only records holds and delegates: it creates no data source of its own.
        val wrapper = source("localonly/PlaybackFileTrackingMediaSourceFactory.kt").code
        assertFalse(Regex("""\b(DataSource|DefaultDataSource|HttpDataSource|OkHttp\w*|URLConnection|LocalOnlyDataSource)\b""").containsMatchIn(wrapper))
        assertTrue(Regex("""\bdelegate\s*\.\s*createMediaSource\s*\(""").containsMatchIn(wrapper))
    }

    @Test
    fun scannerIgnoresCommentsAndStringsButKeepsCode() {
        val parsed = KotlinSource.parse(
            """
            // HttpURLConnection in a comment
            /* nested /* Socket */ still a comment */
            val a = "https://example.org ${'$'}{value.size} HttpURLConnection"
            val b = ""${'"'}raw "Socket" text""${'"'}
            val c = '"'
            val d = url.openConnection()
            """.trimIndent()
        )
        assertFalse(parsed.code.contains("HttpURLConnection"))
        assertFalse(parsed.code.contains("Socket"))
        assertTrue(parsed.code.contains("url.openConnection()"))
        assertTrue(parsed.strings.any { it.startsWith("https://example.org") })
    }

    private fun source(path: String): KotlinSource = sources[path] ?: error("Missing source $path")

    /** A source of another build type's source set, e.g. src/debug/java/... */
    private fun buildTypeSource(buildType: String, path: String): KotlinSource {
        val file = File(root.path.replace("src/main/java", "src/$buildType/java").replace("src\\main\\java", "src\\$buildType\\java"), path)
        check(file.isFile) { "Missing $buildType source $path" }
        return KotlinSource.parse(file.readText())
    }

    /** Every Kotlin source a build type adds to the main ones. */
    private fun buildTypeSources(buildType: String): Map<String, KotlinSource> {
        val directory = File(root.path.replace("src/main/java", "src/$buildType/java").replace("src\\main\\java", "src\\$buildType\\java"))
        check(directory.isDirectory) { "Missing $buildType sources" }
        return directory.walkTopDown().filter { it.isFile && it.extension == "kt" }
            .associate { it.relativeTo(directory).invariantSeparatorsPath to KotlinSource.parse(it.readText()) }
    }

    private companion object {
        const val LRCLIB_PROVIDER = "online/lyrics/LrclibProvider.kt"
        const val LYRICS_SEARCH_PACKAGE = "online/lyricsearch/"
        const val LYRICS_SEARCH_CONTROLLER = "online/lyricsearch/OnlineLyricsSearchController.kt"
        const val LYRICS_SOURCE = "online/lyricsearch/OnlineLyricsSource.kt"
        const val LYRICS_SEARCH_HOST = "online/OnlineLyricsSearchHost.kt"
        const val DEVELOPMENT_HOOK = "online/lyricsearch/OnlineLyricsDevelopment.kt"
        const val MUSICBRAINZ_PROVIDER = "online/musicbrainz/MusicBrainzProvider.kt"
        const val MUSICBRAINZ_CLIENT = "online/musicbrainz/MusicBrainzClient.kt"
        const val WIKIMEDIA_PROVIDER = "online/wikimedia/WikimediaProvider.kt"
        const val WIKIMEDIA_CLIENT = "online/wikimedia/WikimediaClient.kt"
        const val ARTIST_PICTURE_SOURCE = "online/artistpictures/OnlineArtistPictureSource.kt"
        const val ARTIST_PICTURES_DEVELOPMENT_HOOK = "online/artistpictures/OnlineArtistPicturesDevelopment.kt"
        const val ARTIST_PICTURES_PACKAGE = "online/artistpictures/"
        const val ARTIST_PICTURE_LICENSE = "online/artistpictures/ArtistPictureLicense.kt"
        const val ARTIST_PICTURE_DISCOVERY = "online/artistpictures/ArtistPictureDiscovery.kt"
        const val ARTIST_PICTURE_DOWNLOAD = "online/artistpictures/ArtistPictureDownload.kt"
        const val ARTIST_PICTURE_IMPORT = "online/artistpictures/ArtistPictureImport.kt"
        const val ARTIST_PICTURE_ASSIGNMENT_PACKAGE = "online/artistpictureassignment/"
        const val ARTIST_PICTURE_ASSIGNER = "online/artistpictureassignment/OnlineArtistPictureAssigner.kt"
        const val ARTIST_PICTURE_SEARCH_HOST = "online/OnlineArtistPictureSearchHost.kt"
        const val ARTIST_PICTURE_SEARCH_PACKAGE = "online/artistpicturesearch/"
        const val ARTIST_PICTURE_SEARCH_CONTROLLER = "online/artistpicturesearch/OnlineArtistPictureSearchController.kt"
        const val ARTIST_PICTURE_SEARCH_SCREEN = "ui/library/OnlineArtistPictureSearchScreen.kt"
        const val ARTIST_PICTURE_SEARCH_PRESENTATION = "ui/library/OnlineArtistPicturePresentation.kt"
        const val ARTIST_PICTURE_INFO = "ui/library/ArtistPictureInfo.kt"
        const val COVER_ART_PACKAGE = "online/coverart/"
        const val COVER_ART_PROVIDER = "online/coverart/CoverArtArchiveProvider.kt"
        const val COVER_ART_REQUESTS = "online/coverart/CoverArtRequests.kt"
        const val COVER_ART_CLIENT = "online/coverart/CoverArtArchiveClient.kt"
        const val COVER_ART_DOWNLOAD = "online/coverart/CoverArtDownload.kt"
        const val ALBUM_ARTWORK_PACKAGE = "online/albumartwork/"
        const val ALBUM_ARTWORK_SOURCE = "online/albumartwork/OnlineAlbumArtworkSource.kt"
        const val ALBUM_ARTWORK_DISCOVERY = "online/albumartwork/OnlineAlbumArtworkDiscovery.kt"
        const val ALBUM_ARTWORK_PREVIEW = "online/albumartwork/OnlineAlbumArtworkPreview.kt"
        const val ALBUM_ARTWORK_DEVELOPMENT_HOOK = "online/albumartwork/OnlineAlbumArtworkDevelopment.kt"
        const val ALBUM_ARTWORK_SEARCH_PACKAGE = "online/albumartworksearch/"
        const val ALBUM_ARTWORK_SEARCH_CONTROLLER = "online/albumartworksearch/OnlineAlbumArtworkSearchController.kt"
        const val ALBUM_ARTWORK_ASSIGNMENT_PACKAGE = "online/albumartworkassignment/"
        const val ALBUM_ARTWORK_ASSIGNER = "online/albumartworkassignment/OnlineAlbumArtworkAssigner.kt"
        const val ALBUM_ARTWORK_EMBEDDING_PACKAGE = "online/albumartworkembedding/"
        const val ARTWORK_EMBEDDING_PACKAGE = "artworkembedding/"
        const val ARTWORK_EMBEDDER = "artworkembedding/AlbumArtworkEmbedder.kt"
        const val ARTWORK_EMBEDDING_MODELS = "artworkembedding/AlbumArtworkEmbeddingModels.kt"
        const val ARTWORK_EMBED_STATUS = "artworkembedding/AlbumArtworkEmbedStatus.kt"
        const val LOCAL_ARTWORK_EMBEDDING = "artworkembedding/LocalAlbumArtworkEmbedding.kt"
        const val LOCAL_ARTWORK_IMAGES = "artworkembedding/LocalAlbumArtworkImages.kt"
        const val ALBUM_ARTWORK_EMBEDDER = "online/albumartworkembedding/OnlineAlbumArtworkEmbedder.kt"
        const val ALBUM_ARTWORK_WORKFLOW_PACKAGE = "online/albumartworkworkflow/"
        const val ALBUM_ARTWORK_WORKFLOW = "online/albumartworkworkflow/OnlineAlbumArtworkWorkflow.kt"
        const val ALBUM_ARTWORK_IMAGE_DECODER = "online/albumartworkworkflow/AndroidOnlineAlbumArtworkImageDecoder.kt"
        const val ALBUM_ARTWORK_SEARCH_HOST = "online/OnlineAlbumArtworkSearchHost.kt"
        const val ALBUM_ARTWORK_SEARCH_SCREEN = "ui/library/OnlineAlbumArtworkSearchScreen.kt"
        const val ALBUM_ARTWORK_SEARCH_PRESENTATION = "ui/library/OnlineAlbumArtworkPresentation.kt"
        const val ALBUM_ARTWORK_MANAGEMENT = "ui/library/AlbumArtworkManagementDialog.kt"
        const val ALBUM_ARTWORK_PROVENANCE = "data/SavedAlbumArtworkProvenance.kt"
        const val METADATA_PACKAGE = "online/metadata/"
        const val METADATA_SOURCE = "online/metadata/OnlineMetadataSource.kt"
        const val METADATA_COMPARISON = "online/metadata/OnlineMetadataComparison.kt"
        const val METADATA_DEVELOPMENT_HOOK = "online/metadata/OnlineMetadataDevelopment.kt"
        const val METADATA_SEARCH_PACKAGE = "online/metadatasearch/"
        const val METADATA_SEARCH_CONTROLLER = "online/metadatasearch/OnlineMetadataSearchController.kt"
        const val METADATA_PLANNING_PACKAGE = "online/metadataplanning/"
        const val METADATA_PLAN_CONTROLLER = "online/metadataplanning/OnlineMetadataPlanController.kt"
        const val METADATA_APPLICATION_PACKAGE = "online/metadataapplication/"
        const val METADATA_APPLIER = "online/metadataapplication/OnlineMetadataApplier.kt"
        const val METADATA_FILE_WRITES = "online/metadataapplication/OnlineMetadataFileWrites.kt"
        const val METADATA_BATCH_PACKAGE = "online/metadatabatch/"
        const val METADATA_BATCH_APPLIER = "online/metadatabatch/OnlineMetadataBatchApplier.kt"
        const val METADATA_BATCH_SELECTOR = "online/metadatabatch/OnlineMetadataBatchSelector.kt"
        const val METADATA_WORKFLOW_PACKAGE = "online/metadataworkflow/"
        const val METADATA_WORKFLOW = "online/metadataworkflow/OnlineMetadataWorkflow.kt"
        const val METADATA_BATCH_WORKFLOW = "online/metadataworkflow/OnlineMetadataBatchWorkflow.kt"
        const val METADATA_BATCH_WORKFLOW_MODELS = "online/metadataworkflow/OnlineMetadataBatchWorkflowModels.kt"
        const val METADATA_BATCHES = "online/metadataworkflow/OnlineMetadataBatches.kt"
        const val METADATA_SEARCH_HOST = "online/OnlineMetadataSearchHost.kt"
        const val METADATA_BATCH_HOST = "online/OnlineMetadataBatchHost.kt"
        const val METADATA_SEARCH_SCREEN = "ui/tageditor/OnlineMetadataSearchScreen.kt"
        const val METADATA_SEARCH_PRESENTATION = "ui/tageditor/OnlineMetadataSearchPresentation.kt"
        const val METADATA_BATCH_SCREEN = "ui/tageditor/OnlineMetadataBatchScreen.kt"
        const val METADATA_BATCH_GROUP_PANE = "ui/tageditor/OnlineMetadataBatchGroupPane.kt"
        const val METADATA_BATCH_REVIEW_PANE = "ui/tageditor/OnlineMetadataBatchReviewPane.kt"
        const val METADATA_BATCH_PRESENTATION = "ui/tageditor/OnlineMetadataBatchPresentation.kt"
        val METADATA_BATCH_INTERFACE =
            setOf(METADATA_BATCH_SCREEN, METADATA_BATCH_GROUP_PANE, METADATA_BATCH_REVIEW_PANE, METADATA_BATCH_PRESENTATION)
        const val EMBEDDED_METADATA_REVIEW = "data/EmbeddedMetadataReview.kt"
        const val SYNTHETIC_ARTWORK_POLICY = "data/backup/SyntheticArtworkPolicy.kt"
        const val IMAGES_PACKAGE = "online/images/"
        const val IMAGE_INSPECTOR = "online/images/OnlineImageInspector.kt"
        const val MUSICBRAINZ_RELEASE_PARSER = "online/musicbrainz/MusicBrainzReleaseParser.kt"
        const val MUSICBRAINZ_RELEASE_MODELS = "online/musicbrainz/MusicBrainzReleaseModels.kt"
        val CATALOG_PACKAGES = listOf("online/catalog/", "online/musicbrainz/", "online/wikimedia/", "online/artistpictures/",
            IMAGES_PACKAGE, COVER_ART_PACKAGE, ALBUM_ARTWORK_PACKAGE, METADATA_PACKAGE)
    }

    /** Kotlin source split into code (comments and literals removed) and string literal contents. */
    private class KotlinSource(val code: String, val strings: List<String>) {
        companion object {
            fun parse(text: String): KotlinSource {
                val code = StringBuilder(text.length)
                val strings = mutableListOf<String>()
                var i = 0
                while (i < text.length) {
                    when {
                        text.startsWith("//", i) -> i = text.indexOf('\n', i).let { if (it < 0) text.length else it }
                        text.startsWith("/*", i) -> i = skipBlockComment(text, i)
                        text.startsWith("\"\"\"", i) -> {
                            var end = text.indexOf("\"\"\"", i + 3).let { if (it < 0) text.length else it }
                            while (end + 3 < text.length && text[end + 3] == '"') end++
                            strings += text.substring(i + 3, minOf(end, text.length))
                            code.append("\"\"")
                            i = minOf(end + 3, text.length)
                        }
                        text[i] == '"' -> {
                            val end = skipQuoted(text, i, '"')
                            strings += text.substring(i + 1, maxOf(i + 1, end - 1))
                            code.append("\"\"")
                            i = end
                        }
                        text[i] == '\'' -> {
                            i = skipQuoted(text, i, '\'')
                            code.append("' '")
                        }
                        else -> code.append(text[i++])
                    }
                }
                return KotlinSource(code.toString(), strings)
            }

            /** Kotlin block comments nest. */
            private fun skipBlockComment(text: String, start: Int): Int {
                var depth = 0
                var i = start
                while (i < text.length) {
                    when {
                        text.startsWith("/*", i) -> { depth++; i += 2 }
                        text.startsWith("*/", i) -> { depth--; i += 2; if (depth == 0) return i }
                        else -> i++
                    }
                }
                return text.length
            }

            /** Returns the index after the closing quote; templates `${...}` are skipped whole. */
            private fun skipQuoted(text: String, start: Int, quote: Char): Int {
                var i = start + 1
                while (i < text.length) {
                    val c = text[i]
                    when {
                        c == '\\' -> i += 2
                        c == quote -> return i + 1
                        c == '\n' -> return i
                        quote == '"' && text.startsWith("\${", i) -> {
                            var depth = 1
                            i += 2
                            while (i < text.length && depth > 0) {
                                when (text[i]) {
                                    '{' -> depth++
                                    '}' -> depth--
                                }
                                i++
                            }
                        }
                        else -> i++
                    }
                }
                return text.length
            }
        }
    }
}
