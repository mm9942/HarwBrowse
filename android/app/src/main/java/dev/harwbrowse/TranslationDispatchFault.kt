package dev.harwbrowse

/** Only fixed native failure codes become user-visible diagnostic text.
 * Provider errors may contain private source data or credentials and must
 * never be displayed/logged by interpolating exception messages. */
internal enum class TranslationDispatchFault(val message:String) {
    Timeout("Die Modellanfrage hat das Zeitlimit erreicht."),
    RequestFailed("Der Modellanbieter hat die Anfrage nicht erfolgreich beantwortet."),
    InvalidJson("Das Modell hat kein gültiges Übersetzungsformat geliefert."),
    RouteUnavailable("Modellverbindung oder Freigabe nicht mehr verfügbar."),
    Incomplete("Die Modellantwort wurde nicht vollständig abgeschlossen."),
    UsageMissing("Der Anbieter hat keine vollständigen Verbrauchsdaten geliefert."),
    OutputBudget("Die Modellantwort überschreitet das freigegebene Ausgabelimit."),
    Admission("Die Modellanfrage wurde nicht bestätigt."),
    ToolReply("Die Modellantwort enthält unzulässige Tool-Aufrufe."),
    MissingText("Die Modellantwort enthält keinen Übersetzungstext."),
    Oversized("Die Modellantwort ist zu groß."),
    SlotCount("Die Anzahl der übersetzten Textbausteine stimmt nicht überein."),
    InvalidLiteral("Mindestens ein übersetzter Textbaustein ist ungültig."),
    Unknown("Modellanfrage oder Ergebnisprüfung nicht bestätigt.");

    companion object {
        fun fromNativeDetail(detail:String):TranslationDispatchFault=when(detail) {
            "Local app-model request timed out; no automatic retry"->Timeout
            "Local app-model request failed; no automatic retry"->RequestFailed
            "Invalid document translation response"->InvalidJson
            "The selected local app-model route is unavailable or changed"->RouteUnavailable
            "Local app-model response incomplete"->Incomplete
            "Local app-model usage missing"->UsageMissing
            "Local app-model output budget exceeded"->OutputBudget
            "Local app-model request not admitted"->Admission
            "Local app-model response used tools"->ToolReply
            "Document translation response missing text"->MissingText
            "Document translation response oversized"->Oversized
            "Document translation response count mismatch"->SlotCount
            "Document translation response invalid literal"->InvalidLiteral
            else->Unknown
        }
    }
}

internal class TranslationDispatchException(val fault:TranslationDispatchFault):Exception(fault.message)
