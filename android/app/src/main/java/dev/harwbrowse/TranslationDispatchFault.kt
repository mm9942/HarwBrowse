package dev.harwbrowse

/** Only fixed native failure codes become user-visible diagnostic text.
 * Provider errors may contain private source data or credentials and must
 * never be displayed/logged by interpolating exception messages. */
internal enum class TranslationDispatchFault(val message:String) {
    Timeout("Die Modellanfrage hat das Zeitlimit erreicht."),
    RequestFailed("Der Modellanbieter hat die Anfrage nicht erfolgreich beantwortet."),
    InvalidJson("Das Modell hat kein gültiges Übersetzungsformat geliefert."),
    RouteUnavailable("Modellverbindung oder Freigabe nicht mehr verfügbar."),
    SourceChanged("Der lokal freigegebene Seitentext hat sich während der Anfrage geändert."),
    Incomplete("Die Modellantwort wurde nicht vollständig abgeschlossen."),
    UsageMissing("Der Anbieter hat keine vollständigen Verbrauchsdaten geliefert."),
    OutputBudget("Die Modellantwort überschreitet das freigegebene Ausgabelimit."),
    Admission("Die Modellanfrage wurde nicht bestätigt."),
    ToolReply("Die Modellantwort enthält unzulässige Tool-Aufrufe."),
    MissingText("Die Modellantwort enthält keinen Übersetzungstext."),
    Oversized("Die Modellantwort ist zu groß."),
    SlotCount("Die Anzahl der übersetzten Textbausteine stimmt nicht überein."),
    InvalidLiteral("Mindestens ein übersetzter Textbaustein ist ungültig."),
    PlanUsageLimit("ChatGPT hat ein Anfrage- oder Nutzungslimit gemeldet."),
    PlanUnavailable("Die ChatGPT-Plan-Nutzung ist derzeit nicht verfügbar."),
    PlanNotEligible("Für dieses ChatGPT-Konto oder diesen Workspace ist die Plan-Nutzung nicht freigegeben."),
    PlanPolicy("ChatGPT hat diese Anfrage aufgrund einer Zugriffs- oder Richtlinienprüfung abgelehnt."),
    PlanUnsupported("ChatGPT unterstützt einen Bestandteil der Modellanfrage nicht."),
    PlanAuth("ChatGPT hat die Konto-Autorisierung nicht akzeptiert. Bitte Konto prüfen."),
    ModelMismatch("Der Anbieter hat nicht das bestätigte Modell geliefert."),
    ModelRefusal("Das Modell hat die Übersetzung abgelehnt."),
    StreamProtocol("Die Antwort des Modells entspricht nicht dem erwarteten Responses-Format."),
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

internal class TranslationDispatchException(
    val fault:TranslationDispatchFault,
    val batch:Int?=null,
    val requests:Int?=null,
    val httpStatus:Int?=null,
    val requestId:String?=null,
    val reportedTokens:Long?=null,
    val approvedTokens:Long?=null,
    val reasoningTokens:Long?=null,
):Exception(fault.message) {
    // Only numeric bounds and the fixed fault text cross the UI boundary.
    val description:String get() = buildString {
        append(fault.message)
        if(batch!=null&&requests!=null&&batch in 1..requests&&requests<=128)append(" Anfrage $batch/$requests.")
        if(httpStatus!=null&&httpStatus in 100..599)append(" HTTP $httpStatus.")
        if(reportedTokens!=null&&reportedTokens>0&&approvedTokens!=null&&approvedTokens in 1..65536){
            append(" Ausgabe $reportedTokens/$approvedTokens Tokens.")
            if(reasoningTokens!=null&&reasoningTokens in 0..reportedTokens)append(" Reasoning: $reasoningTokens.")
        }
    }
}

