# HarwBrowse / Harwness — gemeinsame Presentation-Compiler-Richtung
**Entscheidung 26.12.2026, 19:29 CET.** Planungs- und Koordinationsvorgabe; kein Implementierungsnachweis und keine Freigabe zur Änderung von Harwness dev.

## Mia's Anforderungen
- HarwBrowse ist ein normaler Android-Browser. Übersetzen ersetzt den sichtbaren Text an der Originalseite; kein erzwungener Reader-Modus. Frontend steuert die Übersetzung, kein Browserzugriff des LLM.
- Automatisch semantische Bereiche unterscheiden: Navigation, Menü, Buttons, kurze Labels, Überschriften, Kapitel/Artikelprosa, Fußnoten. Site-UI-Konsistenz und Werk-Memory sind getrennt. General-Web-Memory kann site-/themenbezogen sein; neue Werke sind eigenständige Räume.
- Eigene deklarative, typisierte Routing-Sprache („dieser Text gehört dahin“). Der Frontend-Compiler verarbeitet die Ausgabe des LLM und setzt sie in die bestehenden Darstellungsziele ein.
- Den Compiler vollständig als allgemeine Harwness-Komponente konzipieren, mit Chat-/Session-Integration, Android-App, TUI, Web und dem bestehenden Harw-Browser-Modul. HarwBrowse ist der erste spezialisierte Consumer.

## Nachgewiesene Ausgangspunkte
Harwness dev wurde auf ed1c1b50b612fe62fea101429b3510fb17dbb168 überprüft:
- [harw-protocol/items.rs](https://github.com/mm9942/Harwness/blob/ed1c1b50b612fe62fea101429b3510fb17dbb168/harw-protocol/src/items.rs): getaggte TurnItems, ItemId, AssistantMessageItem mit ContentPart (Text, ImageUrl, Media). Neue Presentation-Variante benötigt explizite Kompatibilitätsstrategie, kein blindes nachträgliches JSON.
- [harw-protocol/events.rs](https://github.com/mm9942/Harwness/blob/ed1c1b50b612fe62fea101429b3510fb17dbb168/harw-protocol/src/events.rs): Turn-/Session-Events, ItemAdded, typed tool lifecycle und Turnabschluss.
- [harw-tui/history_cell.rs](https://github.com/mm9942/Harwness/blob/ed1c1b50b612fe62fea101429b3510fb17dbb168/harw-tui/src/history_cell.rs): neun getypte HistoryCell-Implementierungen, ToolCell/SubAgentCell über Lebenszyklus aktualisierbar, Sanitization separat.
- [harw-tui/markdown.rs](https://github.com/mm9942/Harwness/blob/ed1c1b50b612fe62fea101429b3510fb17dbb168/harw-tui/src/markdown.rs): kleiner streamingtoleranter Markdown-Parser rendert direkt Ratatui Lines; keine Ausführung von Modelltext.
- [harw-tui/mission/projection.rs](https://github.com/mm9942/Harwness/blob/ed1c1b50b612fe62fea101429b3510fb17dbb168/harw-tui/src/mission/projection.rs): pure read-only Projektionen der Agenten-/Job-Fakten; Darstellung verleiht keine Autorität.
- [harw-browser/lib.rs](https://github.com/mm9942/Harwness/blob/ed1c1b50b612fe62fea101429b3510fb17dbb168/harw-browser/src/lib.rs) pure Browser-Vertragsschicht; [observation.rs](https://github.com/mm9942/Harwness/blob/ed1c1b50b612fe62fea101429b3510fb17dbb168/harw-browser/src/observation.rs) hat BrowserObservation mit Context-ID, Revision, DocumentIdentity, semantischen Rollen, accessible names, Bounding Boxes; [page_bridge.rs](https://github.com/mm9942/Harwness/blob/ed1c1b50b612fe62fea101429b3510fb17dbb168/harw-browser/src/page_bridge.rs) versionierte begrenzte Bridge, Werte untrusted.
- [harw-browser-thirtyfour/lib.rs](https://github.com/mm9942/Harwness/blob/ed1c1b50b612fe62fea101429b3510fb17dbb168/harw-browser-thirtyfour/src/lib.rs): getrennter Firefox/WebDriver-BiDi-Adapter, keine Ausführung model-supplied JS. [harw-tool-browser/lib.rs](https://github.com/mm9942/Harwness/blob/ed1c1b50b612fe62fea101429b3510fb17dbb168/harw-tool-browser/src/lib.rs): prepare/dispatch und operator-granted Herkunft, Profile, Limits. Keine Vermischung von Nutzer-Browser-Sitzung und Agentenbrowser-Rechten.
- [OpenAI Intelligent UI, 18. Dezember 2026](https://openai.com/index/how-we-built-intelligent-ui/): Architekturvorbild ist inkrementeller Compiler, Client-Runtime und native Render-Backends. Harw muss nicht Markdown/JSX/JS als ausführbare Modellsprache übernehmen. Eigener eng begrenzter Vertrag ist insbesondere für DOM-Text-Patches erforderlich.

## Gemeinsame Schnittstellengrenze (Vorschlag, von drei Sessions abzustimmen)
```
Browser observation | Turn items | runtime facts
       -> Typed source adapter -> Semantic IR + authority-bound scope
       -> Model value / component proposal (no authority)
       -> strict parser + bounded validation + deterministic compilation
       -> versioned patch/event + state reducer
       -> WebView text patch | Compose | Ratatui | Web
```
Pure Compiler-/IR-Bibliothek und explizite Render-Ports in Harwness planen. TranslationRoutingIR ist ein enger spezialisierter Dialekt, nicht beliebige UI-Erzeugung. Typed Node/Slot/Component IDs, DOM generation, observation revision, source hash, role, group ordering, locale, explicit MemoryBinding, expected output set, schema version. Keine Modell-Selektoren, DOM-Befehle, Code, beliebige URLs oder impliziten Tools. Browser-Observation-Vertrag erweitern/wiederverwenden, nicht den Firefox-Adapter oder Agentenbrowser vollständig in Android einbauen.

Chat-Backend: sichere primitive Message-/Text-/List-/Table-/Status-/Graph-/Selection-Komponenten, vorhersehbare native Backend-Darstellung, terminal-safe Plaintext-Fallback und Capability-Aushandlung für ältere Clients. Incremental Commit pro vollständig validierter Gruppe, stabile IDs/State/Focus, scroll, resize, attach/reconnect und revision/cursor-bound replay. Interaktive Aktionen erzeugen getypte ActionIntent-Vorschläge, deren Wirkung ausschließlich vom bestehenden autorisierten Harw Dispatcher und Human Approval ausgeht. Keine neue Authority, kein Cross-Session oder Host-Zugriff durch UI.

Browser-Backend: nur vom Nutzer selbst geladene und zur Verarbeitung zulässige sichtbare Textknoten; keine kapitelweise automatische Navigation, keine Crawls oder unzulässige Datensammlung. Model input auf erlaubte Textdaten beschränkt; DOM-Apply durch trusted fixed app code auf exakte IDs unter aktueller Revision/Origin/Generation, native Form-/Sessiondaten und private HTML-Felder nie mitsenden. Rückkehr zum Original reversibel. Normale Browservorgänge unverändert.

### Gemeinsamer zusätzlicher Acceptance Case
Synthetische HTML-Fixture mit zwei geschützten Links (/map und /notes), deren Labels beim Übersetzen korrekt zugeordnet bleiben. Bewusst umgekehrte geschützte Inline-Span-Reihenfolge als zweites Mock-Ergebnis. V0 erhält die protected span IDs und Reihenfolge, prüft gruppierte Slot-Identität und Quellhashes. Fehlender, veralteter oder nicht darstellbarer Slot: gesamten Satz im Original belassen, Partial-Status, unabhängige Gruppen können weiter übersetzen. Golden-Label-Check separat vom Struktur-/Schema-Check; richtige IDs und unveränderte HREFs allein beweisen nicht semantische Richtigkeit. Inspiration: [OASIS XLIFF 2.2 inline codes](https://docs.oasis-open.org/xliff/xliff-core/v2.2/xliff-core-v2.2-part1.html).

## Zusammenarbeit
- feature/android-browser: Android-Vertrag und safe Mock-Prototyp nach Plan. Owner Android.
- planning/harwness-integration: allgemeiner Compiler/Presentation-Verträge, Browser-Integration, native Backends und Migration. Owner Harwness.
- planning/scoped-memory: Kontext-/Speicher-/Routing-Verträge und fachliche Trennung. Owner Memory.
Alle arbeiten auf dem initialen gemeinsamen Seed 00345e5317c71f993a8c95e55d75e0892a01e704 und lesen dieses Zusatzdokument von main. Eigene Branches und lokale Arbeitsbereiche, konkrete Vertragsabstimmung über die autorisierten Codex-Sessions. Keine Merge-/Veröffentlichung, keine Änderungen an Harwness dev, keine echte Provider-Inferenz bis spezifisch freigegeben.


## Implementierungsstand Beta 17

Der gemeinsame Live-Dialekt ist jetzt in Harwness PR #242
`15e1a82364431fbfd01290e8896930c994eb1c5c` implementiert und über die native
Provider-SDK-Schnittstelle mit HarwBrowse verbunden. Die Browser-IR entsteht
vor der Übersetzung aus den tatsächlich gerenderten, zulässigen sichtbaren
DOM-Text-Slots. Rust kompiliert den strukturierten Modellwert zum typisierten
Patch; der WebView-Adapter übernimmt ausschließlich die bestätigten
CharacterData-Änderungen. Siehe [SDK-Vertrag](../integration/common-harw-provider-sdk.md#native-live-renderer-ir-beta-17).
