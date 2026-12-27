# HarwBrowse — Architekturentwurf
Stand 26.12.2026 · Planungsentwurf · Projektname vorläufig

## 1. Zielbild

Eine lokal laufende, eigenständige Open-Source-Browser-App für Android. Eine Person besucht eine beliebige Webseite selbst in einem ganz normalen Browserfenster. Sie drückt Übersetzen; die aktuelle Webseite bleibt dieselbe, einschließlich URL, Design, Links, Navigation und interaktiver Elemente. Sichtbare, geeignete Textknoten werden direkt durch die Übersetzung ersetzt, standardmäßig auf Deutsch; Englisch und weitere Sprachen auswählbar. Es gibt keinen erzwungenen Reader-Modus. Übersetzung ist kein Chatbot-Dialog und kein Modelltraining. Der Browser besitzt ein lokales, kontextabhängiges Gedächtnis. Websites, Themen und erkannte Werke können eigene Memory-Räume erhalten; bei erneutem Besuch wird der passende Raum wiedergefunden. Die erste spezialisierte Domäne sind japanische Webnovels.

Nicht-Ziele der ersten Version: eigener Chromium-Fork, allgemeiner Agentenhost, automatischer Website-Crawler, Spiegelserver, zentrale Übersetzungsbibliothek, Umgehung von Login, Bezahlschranken, DRM oder Nutzungsbeschränkungen, unaufgeforderter Verbrauch von Provider-Kontingenten. Browser-Erweiterungen und Ready-Integration sind spätere Clients derselben semantischen Engine, keine Voraussetzung für die APK.

## 2. Ansätze und Entscheidung

- **Android Browser mit In-Page Translation (gewählt):** Android System WebView (Chromium/Blink), Kotlin/Compose, Rust/UniFFI. Browser-UI, kontrollierter DOM-Adapter und persistenter lokaler Core. UI/Webinhalt und Netzwerkauthentifizierung sind entkoppelt. Eine eigene Reader-Ansicht wäre nur ein optionales späteres Extra.
- **Firefox WebExtension:** sinnvoll für spätere Darstellung direkt in bestehenden Seiten. Unterstützt Android, aber nicht alle Desktop-APIs; insbesondere Native Messaging fehlt auf Android. Keine Voraussetzung für die erste APK.
- **Chrome WebExtension:** gemeinsame WebExtension-Oberfläche für Desktop möglich, nicht verlässlich als lokale Lösung in gewöhnlichem Android Chrome. Kein Browser-Fork.
- GeckoView könnte später als Alternative hinter derselben Browser-Port-Schnittstelle geprüft werden.

## 3. Wiederverwendung statt Großprojekt als Dependency

Quellcode-Spotcheck am 26.12.:
- [Ready Cargo workspace](https://github.com/mm9942/Ready/blob/main/Cargo.toml): GPL-3.0-or-later, Rust 1.98, SQLite/rusqlite, UniFFI 0.32.2, Tokio. Wiederverwendbare Muster für Store, atomare Änderungen, Bookmarks, Backup und Reader-Einstellungen.
- [Ready rd-ffi](https://github.com/mm9942/Ready/blob/main/crates/rd-ffi/src/lib.rs): getypte Provider-/Chat-Schnittstellen, ChatGPT-Modellauflistung, asynchrone oder Callback-Operationen und paginierte Ergebnisse.
- [Ready Android](https://github.com/mm9942/Ready/blob/main/android/app/build.gradle.kts): Compose, Readium, UniFFI-Core, separater BuildConfig-Schalter READY_CHATGPT_PLAN.
- [Harw OAuth](https://github.com/mm9942/Harwness/blob/dev/harw-oauth/src/chatgpt_plan.rs): eigener Plan-Token-Store, Refresh- und Widerrufsmechanismen, Credentials als SecretString; bestehende Serverbindung nicht unverändert in neue App übernehmen.
- [Harw Mobile Routes](https://github.com/mm9942/Harwness/blob/dev/mobile/rust/src/providers.rs): Provider-Metadaten an Keystore gebunden, Responses-/Anthropic-/Chat-Dialekte, UniFFI.
- [Harw Provider HTTP](https://github.com/mm9942/Harwness/blob/dev/harw-provider-http/Cargo.toml): hängt auch an Harw Core, Sandbox und Tools. Daher nicht blind ganzen Runtime-Graph für einen Reader einbinden.

Erst die exakt benötigten Bausteine und ihre transitiven Abhängigkeiten sowie Lizenzkompatibilität abklären, dann kleine Bibliotheken teilen/extrahieren. Keine Kopie von Credentials, privaten Serverprofilen oder Signierschlüsseln. Vorläufig GPL-3.0-or-later, falls Ready-Quellcode übernommen wird; endgültige Lizenzentscheidung vor Veröffentlichung. Kein Remote-Backend nötig. Lokale Inferenz oder API-Key-Provider sind optionale Adapter, nicht erzwungene Fallbacks.

## 4. Projektstruktur (Vorschlag)

```
HarwBrowse/
  crates/
    nb-types/           # IDs, TextNode, PageSnapshot, Output, Provenance
    nb-source/          # pure Normalisierung, Page-Adapter und Werkserkennung
    nb-memory/          # scoped Räume, Lexikon, Aliasindex, Fakten, Korrekturen
    nb-context/         # Auswahl und Token-Budget, Stichtag, Sprachstil
    nb-provider/        # Inference-Port, typed outcomes, Fake für Tests
    nb-provider-http/   # offizieller Responses-Adapter; weitere Provider optional
    nb-oauth/           # app-eigene Registrierung, OAuth, token lifecycle
    nb-translate/       # Orchestrierung, Segmentierung, Validierung, Streaming
    nb-store/           # SQLite, Snapshot, Übersetzungen und Receipt/Job-Status
    nb-ffi/             # schmale UniFFI-Grenze
  android/app/         # Browser, Tabs, DOM-Controller, Memory, Settings
  android/core/        # generierte Kotlin-Bindings, Keystore-Adapter
  fixtures/            # synthetische, lizenzierte oder eigene Text-/HTML-Fixtures
  docs/
```

Dependency-Richtung: types → source/memory/provider → context/translate/store → ffi → Android. Konkrete Provider und persistente Ports werden oben injiziert. Kein harw-core, Agenten-Scheduler, Shell oder DoD im minimalen Übersetzungspfad. Wenn später Harw-Jobs angebunden werden, bleibt dies ein optionaler extern ausgeführter Provider mit separater Autorisierung.

## 5. Browser- und Übersetzungs-Laufzeit

**Normale Browser-Oberfläche:** Adressleiste mit URL, Back/Forward, Reload, Tab-Übersicht, Bookmarks, Verlauf, Einstellungen und Übersetzen-Button. Beispiel:

    [‹] [›] [🔒 kakuyomu.jp/works/... ] [⟳] [2] [⋮]
                       日本語 → Deutsch    [Übersetzen]
    ┌───────────────────────────────────────────────┐
    │ Die echte Webseite; Layout, Links, Login      │
    │ und vorhandene Navigation bleiben erhalten.   │
    │ Übersetzte Überschrift und Absätze im DOM.     │
    └───────────────────────────────────────────────┘
    [Original / Deutsch] [Memory: erkanntes Werk]

Normale WebView-Navigation; HTTPS, Android-WebView-Updates, normale Cookies nur im WebView für die besuchte Seite. Keine native privilegierte Bridge für externe Inhalte. App-eigene Toolbar kann Übersetzung aktivieren und rückgängig machen, unabhängig von Webseiten-JS. Browser-Back/Forward und Tabs bleiben normale Nutzeraktionen. Ein erneuter Seitenbesuch kann zulässige gespeicherte Übersetzungen verwenden. Incognito/private Tabs: keine dauerhaften Übersetzungs-, Memory- oder Verlaufseinträge; externe Inferenz nur ausdrücklich aktiviert.

Der DOM-Controller liest nach dem Nutzerklick die aktuell sichtbaren, geeigneten Textknoten der geladenen Hauptseite mit einem festen, lokal ausgelieferten Skript. Exakte aktive Origin und Dokumentgeneration prüfen. Kein Fetch oder Crawling durch das Skript; keine fremden iframes, Skripte, Styles, Formularwerte, Passwörter, editierbare Inhalte, versteckte Daten, Tokens, Cookies oder private Accountbereiche in den Modellrequest. Auf geschützten/privaten Bereichen bleibt Modellübermittlung standardmäßig aus. Regeln für zulässige Verarbeitung pro Domain prüfen, keine Umgehung technischer Beschränkungen. Bei nicht unterstützter oder unsicherer Seite nur normales Browsen, keine heimliche Datenextraktion.

Aus DOM-Snapshot erzeugt der Core einen strukturierten Textknotenplan. Benachbarte Knoten derselben semantischen Textgruppe werden zusammen übersetzt; HTML-Struktur und Links bleiben unangetastet. Ausgabe muss exakt den angeforderten TextNodeIds zugeordnet sein. Fixed app-owned script ersetzt ausschließlich TextNode.nodeValue (nicht innerHTML, kein eval dynamischer Inhalte), korrekt als Daten serialisierte Modelltexte. Keine vom Modell gelieferten Selektoren, JS, URLs oder DOM-Befehle. Originalwerte pro Dokumentgeneration im lokalen Controller, Rückschalten ohne Neuladen und ohne Seiteffekte auf Formwerte. Navigation, Reload, Mutation und Sprachwechsel invalidieren alte Generation/Node-Revision. Vor Apply originalen Text und Dokumentidentität erneut prüfen; bei DOM-Mutation neu erfassen oder überspringen, nicht einen ähnlichen Knoten treffen. Begrenztes Debounce, kein Endlos-Observer, keine dauerhafte Vollseiten-Neuübersetzung. Scroll-/Focus-Anker erhalten; umgebrochene Übersetzung verändert natürliche Textlänge, aber nicht die Website absichtlich neu gestalten. Keine Garantie pixelgleicher Darstellung.

Mehrere Tabs haben getrennte DocumentEpoch, PendingJobs und Originaltext-Maps. Nur ein angeklickter oder ausdrücklich aktivierter Übersetzungstab verarbeitet Daten. Die erste Version startet auf Klick; optional spätere automatische Übersetzung bei vom Leser selbst geöffneter Seite, nur nach bewusster quellbezogener Aktivierung und Zulässigkeitsprüfung. Übersetzung der sichtbaren Abschnitte zuerst, weitere zulässige Knoten derselben Seite nachladen; keine automatisierte Navigation zur Folgeseite. Teilresultate erst nach vollständiger Validierung pro Batch anzeigen; Fortschritt, Stop, Original und Zielsprachumschalter bleiben in App-Toolbar.

## 6. Kontext, Memory, Übersetzungsqualität

```
PageSnapshot -> SegmentPlan -> ContextSelector
      -> TranslationRequest -> Streaming Provider
      -> OutputValidator -> AtomicCommit -> guarded DOM Apply
                   |-> MemoryProposal -> EvidenceGate -> GlossaryRevision
```

**Memory-Router (vor der Übersetzung):** Default normales Übersetzen ohne dauerhaftes Memory, solange der Nutzer Memory-Nutzung nicht aktiviert hat. Mit aktiviertem kontextabhängigem Memory entscheidet ein deterministischer Router: 
- Novel: Domain-Adapter bestätigt werkstabile ID (Syosetu N-Code bzw. Kakuyomu Work-ID) und Kapitel/Episode. Neues Werk bekommt neuen Raum; bekannte Werk-ID lädt den bestehenden. Domain allein reicht nicht. Keine automatische Gleichsetzung verschiedener Websites/Editionen.
- Allgemeine Webseite: Origin + stabiler Site-/Pfad-/Themenbereich. Beginne mit einem explizit angelegten Site- oder Themenraum; Modell darf passende bestehende Räume oder einen neuen Raum vorschlagen, nicht ohne sichere Bindung fremde Memorys lesen oder zusammenführen. Nutzer kann Raum auswählen, sperren, löschen und umbenennen. Bei unklarer Zuordnung temporärer Kontext, kein globaler Top-k über alles.
- Optional ausdrücklich erlaubte themenbezogene Zuordnung über mehrere Sites; niemals automatische Cross-Origin-Zusammenlegung aufgrund bloßer Ähnlichkeit. Memory dauerhaft nur aus der freigegebenen sichtbaren Seite, kleine belegte Fakten/Terminologie, nicht pauschal komplette Browser-Historie.

Werk-ID = kanonische Quellenkennung + werkstabile ID, nicht Titel oder Hauptfigur. Kapitel-ID quellspezifisch stabil, Quellrevision Hash. Für allgemeine Seiten stabile PageIdentity mit Tracking-Parameter-Bereinigung nur nach Adapterregeln; keine Query-Parameter mit privaten Werten in Modellkontext. TextNodeId = stabile Seite + Dokumentgeneration + lokaler Knotenordinal + Inhaltshash; Übersetzungs-Cache nutzt stabilen SnapshotFingerprint. Zielsprachenspezifische Glossare plus sprachneutrale Entitäten. Pro Werk oder Site/Themenraum private SQLite-Daten:
- EntityId, ursprünglicher Name, Alias, Rollen/Anreden, kanonische Übersetzung, Aussprache, bestätigte/nicht bestätigte Felder.
- Terminologie (Orte, Titel, Magie, Fraktionen), bewusstes Nichtübersetzen bestimmter Wörter und Honorific-Policy.
- StoryFacts, einschließlich Kapitelposition, Quellenabsatz, Evidenz, Unsicherheitsgrad; Beziehungen und offene Referenzen. Kein unbeschränkt wachsender Prompt.
- UserCorrectionLocks mit Revisionsnummer. Modellvorschläge dürfen diese nicht überschreiben.
- Bounded rolling summaries nur als Hilfestellung, Original-/Belegreferenzen behalten; Retention und Löschung pro Werk steuerbar.

Vor jedem Batch Kontext deterministisch zusammenstellen: bestätigte Korrekturen, relevante Entitäten und Aliasse, zeitlich passende StoryFacts und Abschnittsumgebung, Stilregeln. Bei allgemeinen Seiten ein kleines Set relevanter, belegter und autorisierter Site-/Themenfakten statt StoryFacts. Dann Budget begrenzen. Der aktuelle Leserstand/Absatz ist eine Sichtbarkeitsgrenze: keine später entdeckten Beziehungen als Hinweise für frühere Kapitel. Relevanz zunächst per Text/Alias-Index plus explizitem Kontext; Embeddings später optional, lokal bevorzugt. Korrektur von Kapitel 3 invalidiert betroffene gespeicherte Übersetzungsvarianten auch in Kapitel 300; neue Revision ab Aktivierung. Bereits gerenderter Text ändert sich erst an stabiler Grenze bzw. auf Wunsch. Unklarheit bei Pronomen/Geschlecht nicht mit erfundenen Fakten füllen. Figurentitel und semantische Aliasidentität unterscheiden.

Ausgabeformat: pro angeforderter TextNodeId genau ein übersetzter Inhalt, daneben optionale referenzierte Vorschläge; fehlende, doppelte, zusätzliche oder falsch zugeordnete IDs führen zu einer kontrollierten Wiederholung oder sichtbarem Fehler, nicht stiller Textlücke. Stil: literarisch natürlich, vollständig; Erzählperspektive, Sprecher, Dialogstruktur und Negation erhalten; keine Zusammenfassung oder erfundenen Sätze. Qualität lässt sich nicht allein mit JSON-Validierung beweisen; eigene Japanisch-Fixtures, unabhängige menschliche Stichproben und Langzeit-Konsistenzmessung.

## 7. Authentifizierung und Datenschutz

[Offizielles Sign in with ChatGPT](https://developers.openai.com/siwc/quickstart) bietet für lokale Open-Source-Projekte eine direkte autorisierte Nutzung berechtigter ChatGPT-Pläne. Identitätslogin und Konto-Kontingentnutzung sind getrennte Einwilligungen. Die [Open-Source-Referenz](https://developers.openai.com/cookbook/articles/sign-in-with-chatgpt) beschreibt per Installation registrierten Client, Systembrowser/OAuth-PKCE und die öffentliche Responses API. Kein Login-Scraping, keine Wiederverwendung des Codex-Client-IDs oder Browser-Cookies. Genaue Android-Redirect-/Registrierungsunterstützung, berechtigtes Modell und tatsächliche Inferenz im ersten Spike nachweisen; Plus/Pro laut Doku, konkretes Business-Profil nicht voraussetzen. Konto- und Token-Identität separat von Roman-IDs. Refresh single-flight, Keystore-verschlüsselte Speicherung, Widerruf, Logout; keine Credentials in Content Scripts. Token-/Modellabruf und eine abgeschlossene Inferenz sind verschiedene Nachweise. Nutzer sieht gewählten Provider, Modell, Sprache und freigegebenes Kontingent. Ausschließlich explizite Providerwechsel; bei Limit pausieren, Original und gespeicherte Übersetzung bleiben lesbar.

[Android JS-Bridge-Leitlinie](https://developer.android.com/develop/ui/views/layout/webapps/native-api-access-jsbridge): keine native privilegierte Bridge für beliebiges Internet-HTML; bei späteren eigenen lokalen UI-Seiten optional origin-beschränkte Nachrichten; für externe Seiten keinerlei Native-Bridge, nur festes Skript und validierte Rückgabedaten unter aktiver Navigations-Generation. Webseiten- und Romandaten sind untrusted content, auch wenn sie wie Anweisungen aussehen. Provider hat keine Tools, kein Browsing, keinen Zugriff auf Gerätespeicher. Unnötige private Logs aus; Netzwerkfreigabe pro Quelle/Provider transparent und widerrufbar.

**Wichtig für Narō und Kakuyomu:** [Syosetu-Regeln](https://syosetu.com/site/rule/) Art. 14 verbietet automatisierten Zugriff und Datensammlung außerhalb der bereitgestellten API. [Kakuyomu-Nutzungsbedingungen](https://kakuyomu.jp/legal/tos) begrenzen Nutzung fremder Werke auf den rechtlich zulässigen privaten Bereich. Nicht unterstellen, dass eine öffentlich zugängliche Seite jede automatisierte Extraktion oder Drittanbieter-Übermittlung erlaubt. Normale manuelle Browsernavigation, keine automatische Kapitelabfrage, kein Download ganzer Serien, keine öffentliche Verteilung übersetzter Romane. Vor Aktivierung eines Domain-Adapters zulässigen Verarbeitungsweg prüfen; wo unklar, deaktiviert lassen und auf nutzerbereitgestellten/autorisierten Text beschränken. Erste Tests ausschließlich textlich selbst erstellte oder autorisierte Fixtures. Open Source bezeichnet die Software, nicht die Romantexte.

## 8. Persistenz und Jobs

SQLite in App-Privatspeicher, nicht Android-Cache. Persistenter Schlüssel aus Quellrevision, Textknoten-/Plan-ID, Zielsprache, Provider-/Modellrevision, Glossar- und Stilrevision. Original und Übersetzung lokal only soweit erlaubt; keine gemeinsam gehostete Sammlung. Fremdtexte und Übersetzungen nicht in öffentliche Debug-Fixtures; kein Export ohne entsprechende Rechte. Gespeicherte Resultate und private Kontextdaten unabhängig vom flüchtigen Netzwerkcache, gezielte Löschung. Cache löschen darf Scrollanker, Nutzerkorrekturen und zulässige gespeicherte Übersetzungen nicht zerstören.

Job-Zustände: Queued → Running → Committed / Failed / Cancelled / Interrupted. Deduplizierung per Schlüssel, bounded Queue, wenige gleichzeitige Provider-Requests und globale Token-/Ausgabengrenzen. Batch-Reihenfolge abhängig von Kontextrevision; zunächst strikt sequenziell, danach unabhängig validierte parallele Stapel. Navigation/Sprachwechsel erhöht generation; alte Antwort darf nicht in neue Seite geschrieben werden. Abort/cancel beendet Inferenz soweit Provider möglich; nach Prozessabbruch unvollständige Versuche explizit interrupted, unbekannte Ausführung nicht automatisch mehrfach bezahlen. Alle abgeschlossenen Ergebnisse atomar speichern. Kein permanenter Background Service für die erste Version; nur Nutzer-initiierte Verarbeitung der aktuellen Seite und Wiederaufnahme. Arbeit für verschiedene Tabs kann begrenzt parallel laufen, Memory-Commit ist pro Raum revisionsgebunden.

## 9. Abnahmekriterien für v0.1

- Android-App öffnet eine selbst erstellte HTML-Novel-Seite und eine allgemeine HTML-Seite. Klick auf Übersetzen ersetzt Text direkt im bestehenden DOM; URL, Link-HREFs, Elemente, Navigationsverhalten, aktive Eingabefelder und CSS bleiben erhalten. Original-Schalter stellt ursprüngliche Textknoten wieder her.
- Mock-Provider liefert reproduzierbares Ergebnis; realer ChatGPT-Test ausschließlich nach eigener Registrierung, Einwilligung und kleinem synthetischem Prompt.
- Kapitel 1 und 300 teilen einen bestätigten Namen; Kapitel 2 eines anderen Romans derselben Domain nicht. Allgemeine Seite kann einem bestehenden Themenraum zugeordnet werden, unbekannte Seite nutzt zunächst keinen fremden Raum. Unbekannte Pronomen werden nicht zu kanonischen Aussagen. Korrektur wird respektiert; keine späteren StoryFacts in alten Kapiteln.
- Zurück, Sprachwechsel, Doppeltap, Prozessabbruch, Cache-Clear, Offline und Reopen verlieren weder Scrollanker noch bestätigte Inhalte. Stale und fehlerhafte Ergebnisse werden nicht angezeigt.
- Kein Zugriff auf ungenehmigte Domain oder Seite über die Native Bridge, keine Tokens/HTML-Instruktionen im LLM-Output ausführbar. Keinerlei Crawling, keine Übermittlung fremder iframe- oder Formulardaten, keine DOM-Schreiboperation nach Navigation.
- Signierte Debug-/Test-APK mit eigener Application-ID und reproduzierbarer Build-Dokumentation; echte Geräteabnahme auf Mias S26, getrennt vom Unit-Test-Erfolg. Kein Store-Release ohne Freigabe.
