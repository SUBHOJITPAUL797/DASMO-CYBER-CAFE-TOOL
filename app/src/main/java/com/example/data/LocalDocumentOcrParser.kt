package com.example.data

import com.example.network.DocumentAnalysisResult

/**
 * High-Precision On-Device Indian & Cyber-Cafe Document Classifier + Person Name Extractor.
 *
 * Pure Kotlin (zero Android framework dependencies) so every document layout, bilingual header,
 * certificate sentence pattern, and anti-noise blacklist rule can be verified via fast JVM tests.
 */
object LocalDocumentOcrParser {

    /**
     * Quick-tap categories shown in Confirmation & Edit dialogs (users can still type ANY custom type).
     */
    val QUICK_DOCUMENT_CATEGORIES: List<String> = listOf(
        "Aadhaar Card",
        "PAN Card",
        "Voter ID",
        "Passport",
        "Driving License",
        "Birth Certificate",
        "Caste Certificate",
        "Income Certificate",
        "Domicile Certificate",
        "Marksheet",
        "Admit Card",
        "Bank Passbook",
        "Ration Card",
        "Health Card",
        "Labour Card",
        "Electricity Bill",
        "Land Deed",
        "Vehicle RC",
        "Medical Report",
        "Marriage Certificate",
        "Transfer Certificate",
        "Salary Slip",
        "Tax Invoice",
        "Insurance Policy"
    )

    private val COMPACT_ID_CARD_TYPES = setOf(
        "Aadhaar Card",
        "PAN Card",
        "Voter ID",
        "Driving License",
        "Health Card",
        "Labour Card",
        "Ration Card",
        "ID Card",
        "Kisan Credit Card",
        "Senior Citizen Card",
        "Pension Card",
        "Vehicle RC",
        "Document"
    )

    /**
     * Returns true ONLY for wallet/pocket-sized cards that safely fit Front+Back on a single A4 sheet.
     * Full-page A4 certificates, bills, marksheets, statements, deeds, and letters always get separate pages.
     */
    fun isCompactIdCardType(documentType: String): Boolean {
        val canonical = sanitizeDocumentType(documentType)
        return COMPACT_ID_CARD_TYPES.any { it.equals(canonical, ignoreCase = true) }
    }

    /**
     * Centralized, filesystem-safe local filename generator that strictly obeys the user's
     * Portal Filename Setup setting (`nameBeforeType`: `Name_Category` vs `Category_Name`).
     */
    fun buildLocalFileNameBase(
        personName: String,
        documentType: String,
        nameBeforeType: Boolean,
        uniqueSuffix: String? = null
    ): String {
        val cleanedPerson = sanitizeFileNameToken(
            if (personName.isBlank() || personName.equals("Unknown", ignoreCase = true)) {
                "Client_${System.currentTimeMillis() % 100000}"
            } else {
                personName
            }
        ).ifEmpty { "Client_${System.currentTimeMillis() % 100000}" }

        val cleanedCategory = sanitizeFileNameToken(
            documentType.trim().ifEmpty { "Document" }
        ).ifEmpty { "Document" }

        val ordered = if (nameBeforeType) {
            "${cleanedPerson}_${cleanedCategory}"
        } else {
            "${cleanedCategory}_${cleanedPerson}"
        }

        val safeSuffix = uniqueSuffix?.trim()?.filter { it.isLetterOrDigit() }?.take(6)
        return if (!safeSuffix.isNullOrEmpty()) {
            "${ordered}_$safeSuffix"
        } else {
            ordered
        }
    }

    /**
     * Sanitizes a person name or document category into a clean, cross-platform filename segment
     * (never leaves slashes, colons, or duplicate underscores).
     */
    fun sanitizeFileNameToken(raw: String): String {
        return raw.trim()
            .replace(Regex("[/\\\\:*?\"<>|,&()\\[\\]{}]+"), " ")
            .replace(Regex("[^A-Za-z0-9._\\- ]"), " ")
            .trim()
            .replace(Regex("[\\s_]+"), "_")
            .trim('_', '.', '-')
            .take(48)
    }

    /**
     * Returns true when a picked phone/WhatsApp filename is generic (e.g. `IMG_20261211_120102.jpg`,
     * `WhatsApp Image 2026-...jpeg`, `Screenshot_...png`) so auto-OCR naming can suggest a smarter name.
     */
    fun isGenericCameraOrMessagingFileName(fileName: String): Boolean {
        val base = fileName.substringBeforeLast(".").trim().lowercase()
        if (base.length <= 4) return true
        val genericPrefixes = listOf(
            "img_", "img-", "pxl_", "dsc_", "dcim", "photo_", "pic_", "image",
            "whatsapp image", "whatsapp_image", "wa_", "screenshot", "scan_",
            "scanned", "new doc", "new_doc", "untitled", "merged_", "compressed_",
            "shrink_", "camscanner", "doc_", "document", "temp_", "capture"
        )
        if (genericPrefixes.any { base.startsWith(it) }) return true
        val digitRatio = base.count { it.isDigit() }.toFloat() / base.length.toFloat()
        return digitRatio >= 0.55f
    }

    /**
     * Multi-signal weighted document classification (55+ Indian & universal document types +
     * automatic document-title header detection) + 8-layer person name extraction.
     */
    fun extractDetails(fullText: String): DocumentAnalysisResult {
        if (fullText.isBlank()) {
            return DocumentAnalysisResult(personName = "Unknown", documentType = "Document")
        }

        val normalizedText = fullText
            .replace('\r', '\n')
            .replace(Regex("[ \\t]+"), " ")
        val lowercaseText = normalizedText.lowercase()
        val lines = normalizedText.split("\n").map { it.trim() }.filter { it.isNotEmpty() }

        val documentType = classifyDocumentType(normalizedText, lowercaseText)
        val rawName = extractPersonName(normalizedText, lines, documentType)
        val sanName = sanitizePersonName(rawName)
        val sanType = sanitizeDocumentType(documentType, normalizedText)
        return DocumentAnalysisResult(personName = sanName, documentType = sanType)
    }

    /**
     * Classifies document type using weighted multi-signal scoring so secondary ID references
     * (e.g. an Aadhaar number printed on an Income Certificate or Bank Passbook) never override
     * the true document title.
     */
    fun classifyDocumentType(fullText: String, lowercaseText: String = fullText.lowercase()): String {
        val scores = linkedMapOf<String, Int>()
        fun add(type: String, points: Int) {
            scores[type] = (scores[type] ?: 0) + points
        }

        // ─── 1. Civil & Government Certificates (High-priority titles) ───
        if (lowercaseText.contains("birth certificate") || lowercaseText.contains("certificate of birth")) add("Birth Certificate", 28)
        if (lowercaseText.contains("registration of births") || lowercaseText.contains("births & deaths") || lowercaseText.contains("births and deaths")) add("Birth Certificate", 14)
        if (lowercaseText.contains("sub-registrar (birth") || lowercaseText.contains("registrar of birth") || lowercaseText.contains("form-5") || lowercaseText.contains("form no. 5")) add("Birth Certificate", 10)
        if (lowercaseText.contains("place of birth") && lowercaseText.contains("name of mother")) add("Birth Certificate", 10)

        if (lowercaseText.contains("death certificate") || lowercaseText.contains("certificate of death")) add("Death Certificate", 30)
        if (lowercaseText.contains("date of death") || lowercaseText.contains("place of death") || lowercaseText.contains("form-6") || lowercaseText.contains("form no. 6")) add("Death Certificate", 16)

        if (lowercaseText.contains("caste certificate") || lowercaseText.contains("scheduled caste") || lowercaseText.contains("scheduled tribe") || lowercaseText.contains("other backward class")) add("Caste Certificate", 28)
        if (lowercaseText.contains("backward classes welfare") || lowercaseText.contains("obc certificate") || lowercaseText.contains("sc/st/obc") || lowercaseText.contains("sub-caste")) add("Caste Certificate", 16)

        if (lowercaseText.contains("income certificate") || lowercaseText.contains("annual income certificate") || lowercaseText.contains("family income certificate")) add("Income Certificate", 30)
        if ((lowercaseText.contains("annual income") || lowercaseText.contains("total income") || lowercaseText.contains("monthly income")) &&
            (lowercaseText.contains("certify") || lowercaseText.contains("certified") || lowercaseText.contains("rs.") || lowercaseText.contains("rupees"))) {
            add("Income Certificate", 18)
        }

        if (lowercaseText.contains("domicile certificate") || lowercaseText.contains("residential certificate") || lowercaseText.contains("residence certificate")) add("Domicile Certificate", 30)
        if ((lowercaseText.contains("permanent resident") || lowercaseText.contains("ordinary resident") || lowercaseText.contains("bonafide resident")) &&
            (lowercaseText.contains("certify") || lowercaseText.contains("certified"))) {
            add("Domicile Certificate", 18)
        }

        if (lowercaseText.contains("economically weaker section") || lowercaseText.contains("ews certificate") || lowercaseText.contains("income and asset certificate")) {
            add("EWS Certificate", 30)
        }

        if (lowercaseText.contains("unique disability id") || Regex("\\budid\\b").containsMatchIn(lowercaseText) || lowercaseText.contains("disability certificate") || lowercaseText.contains("percentage of disability") || lowercaseText.contains("benchmark disability")) {
            add("Disability Certificate", 28)
        }

        if (lowercaseText.contains("marriage certificate") || lowercaseText.contains("certificate of marriage") || lowercaseText.contains("hindu marriage act") || lowercaseText.contains("special marriage act")) {
            add("Marriage Certificate", 30)
        }
        if (lowercaseText.contains("bridegroom") && lowercaseText.contains("bride")) add("Marriage Certificate", 18)

        if (lowercaseText.contains("legal heir certificate") || lowercaseText.contains("succession certificate") || lowercaseText.contains("warishan certificate") || lowercaseText.contains("varisan certificate")) {
            add("Legal Heir Certificate", 30)
        }

        if (lowercaseText.contains("non-creamy layer") || lowercaseText.contains("non creamy layer") || lowercaseText.contains("ncl certificate")) {
            add("NCL Certificate", 30)
        }

        if (lowercaseText.contains("police verification") || lowercaseText.contains("police clearance certificate") || lowercaseText.contains("pcc certificate")) {
            add("Police Verification", 28)
        }

        if (lowercaseText.contains("affidavit") || lowercaseText.contains("notary public") || lowercaseText.contains("solemnly affirm") || lowercaseText.contains("deponent")) {
            add("Affidavit", 28)
        }

        if (lowercaseText.contains("power of attorney")) {
            add("Power of Attorney", 30)
        }

        if (lowercaseText.contains("rent agreement") || lowercaseText.contains("tenancy agreement") || lowercaseText.contains("lease agreement") || lowercaseText.contains("leave and license")) {
            add("Rent Agreement", 30)
        }

        if (lowercaseText.contains("no objection certificate") || (Regex("\\bnoc\\b").containsMatchIn(lowercaseText) && lowercaseText.contains("objection"))) {
            add("NOC Certificate", 28)
        }

        // ─── 2. Academic & Career Documents ───
        if (lowercaseText.contains("admit card") || lowercaseText.contains("hall ticket") || lowercaseText.contains("admission ticket")) {
            add("Admit Card", 28)
        }
        if (lowercaseText.contains("examination centre") || lowercaseText.contains("exam centre") || lowercaseText.contains("exam center") || lowercaseText.contains("venue of examination")) {
            add("Admit Card", 12)
        }

        if (lowercaseText.contains("transfer certificate") || lowercaseText.contains("school leaving certificate") || lowercaseText.contains("college leaving certificate")) {
            add("Transfer Certificate", 28)
        }
        if (lowercaseText.contains("migration certificate")) {
            add("Migration Certificate", 30)
        }
        if (lowercaseText.contains("character certificate") || lowercaseText.contains("conduct and character")) {
            add("Character Certificate", 28)
        }
        if (lowercaseText.contains("bonafide certificate") || lowercaseText.contains("bonafide student")) {
            add("Bonafide Certificate", 30)
        }
        if (lowercaseText.contains("registration certificate") && (lowercaseText.contains("university") || lowercaseText.contains("board") || lowercaseText.contains("council") || lowercaseText.contains("student"))) {
            add("Registration Certificate", 28)
        }
        if (lowercaseText.contains("fee receipt") || lowercaseText.contains("tuition fee") || lowercaseText.contains("admission receipt") || lowercaseText.contains("fees paid")) {
            add("Fee Receipt", 28)
        }

        if (lowercaseText.contains("marksheet") || lowercaseText.contains("mark sheet") || lowercaseText.contains("marks statement") || lowercaseText.contains("statement of marks") || lowercaseText.contains("grade card") || lowercaseText.contains("memorandum of marks")) {
            add("Marksheet", 26)
        }
        if (lowercaseText.contains("marks obtained") || lowercaseText.contains("total marks") || lowercaseText.contains("sgpa") || lowercaseText.contains("cgpa") || lowercaseText.contains("grand total")) {
            add("Marksheet", 12)
        }
        if (lowercaseText.contains("board of secondary") || lowercaseText.contains("council of higher secondary") || lowercaseText.contains("wbbse") || lowercaseText.contains("wbchse") || lowercaseText.contains("cbse") || lowercaseText.contains("icse")) {
            add("Marksheet", 8)
        }

        if (lowercaseText.contains("provisional certificate") || lowercaseText.contains("passing certificate") || lowercaseText.contains("degree certificate") || lowercaseText.contains("diploma certificate") || lowercaseText.contains("convocation")) {
            add("Passing Certificate", 26)
        }

        if (lowercaseText.contains("curriculum vitae") || lowercaseText.contains("career objective") || (lowercaseText.contains("resume") && (lowercaseText.contains("education") || lowercaseText.contains("skills") || lowercaseText.contains("experience")))) {
            add("Resume", 28)
        }
        if (lowercaseText.contains("experience certificate") || lowercaseText.contains("work experience certificate")) {
            add("Experience Certificate", 30)
        }
        if (lowercaseText.contains("offer letter") || lowercaseText.contains("letter of offer")) {
            add("Offer Letter", 30)
        }
        if (lowercaseText.contains("appointment letter") || lowercaseText.contains("letter of appointment")) {
            add("Appointment Letter", 30)
        }
        if (lowercaseText.contains("relieving letter") || lowercaseText.contains("relieving certificate")) {
            add("Relieving Letter", 30)
        }
        if (lowercaseText.contains("salary slip") || lowercaseText.contains("pay slip") || lowercaseText.contains("payslip") || (lowercaseText.contains("basic pay") && lowercaseText.contains("net pay"))) {
            add("Salary Slip", 28)
        }

        // ─── 3. Banking, Finance, Tax & Business Documents ───
        val isBankStatementLike = lowercaseText.contains("statement of account") ||
            lowercaseText.contains("account statement") ||
            lowercaseText.contains("bank statement") ||
            lowercaseText.contains("mini statement") ||
            (lowercaseText.contains("opening balance") && lowercaseText.contains("closing balance"))
        val hasPassbookWord = lowercaseText.contains("passbook") || lowercaseText.contains("pass book")

        if (hasPassbookWord) {
            add("Bank Passbook", 28)
        }
        val hasIfsc = Regex("\\b[A-Z]{4}0[A-Z0-9]{6}\\b").containsMatchIn(fullText) || lowercaseText.contains("ifsc")
        val hasAccountNo = lowercaseText.contains("account no") || lowercaseText.contains("a/c no") || lowercaseText.contains("acct no") || lowercaseText.contains("cif no") || lowercaseText.contains("customer id")
        val hasBankBrand = lowercaseText.contains("state bank of india") || lowercaseText.contains("punjab national bank") ||
            lowercaseText.contains("bank of baroda") || lowercaseText.contains("bank of india") || lowercaseText.contains("canara bank") ||
            lowercaseText.contains("union bank") || lowercaseText.contains("indian bank") || lowercaseText.contains("uco bank") ||
            lowercaseText.contains("central bank") || lowercaseText.contains("hdfc bank") || lowercaseText.contains("icici bank") ||
            lowercaseText.contains("axis bank") || lowercaseText.contains("bandhan bank") || lowercaseText.contains("kotak mahindra") ||
            lowercaseText.contains("gramin bank") || lowercaseText.contains("post office savings")
        if (!isBankStatementLike || hasPassbookWord) {
            if (hasIfsc && hasAccountNo) add("Bank Passbook", 16)
            if (hasBankBrand && (hasIfsc || hasAccountNo)) add("Bank Passbook", 12)
        }

        if (lowercaseText.contains("statement of account") || lowercaseText.contains("account statement") || lowercaseText.contains("bank statement") || lowercaseText.contains("mini statement")) {
            add("Bank Statement", 32)
        }
        if (lowercaseText.contains("opening balance") && lowercaseText.contains("closing balance")) {
            add("Bank Statement", 18)
        }

        if ((lowercaseText.contains("pay") && lowercaseText.contains("or bearer") && lowercaseText.contains("rupees")) ||
            lowercaseText.contains("valid for 3 months") || lowercaseText.contains("a/c payee") || lowercaseText.contains("cancelled cheque")) {
            add("Cancelled Cheque", 28)
        }

        if (lowercaseText.contains("fixed deposit") || lowercaseText.contains("term deposit receipt") || (lowercaseText.contains("maturity amount") && lowercaseText.contains("interest rate"))) {
            add("FD Receipt", 28)
        }
        if (lowercaseText.contains("loan sanction") || lowercaseText.contains("loan statement") || lowercaseText.contains("repayment schedule") || lowercaseText.contains("emi schedule")) {
            add("Loan Statement", 28)
        }
        if (lowercaseText.contains("employees' provident fund") || Regex("\\bepfo\\b").containsMatchIn(lowercaseText) || lowercaseText.contains("pf passbook") || (Regex("\\buan\\b").containsMatchIn(lowercaseText) && Regex("\\bpf\\b").containsMatchIn(lowercaseText))) {
            add("PF Passbook", 28)
        }
        val isForm16 = lowercaseText.contains("form no. 16") || lowercaseText.contains("form 16") || lowercaseText.contains("certificate under section 203")
        if (isForm16) {
            add("Form 16", 46)
        }
        val isItrAck = lowercaseText.contains("indian income tax return") || lowercaseText.contains("itr-v") || lowercaseText.contains("itr acknowledgement") || (lowercaseText.contains("assessment year") && lowercaseText.contains("gross total income"))
        if (isItrAck) {
            add("ITR Acknowledgement", 46)
        }
        if (lowercaseText.contains("gstin") && (lowercaseText.contains("registration certificate") || lowercaseText.contains("form gst reg"))) {
            add("GST Certificate", 30)
        }
        if (lowercaseText.contains("udyam registration") || lowercaseText.contains("msme certificate") || lowercaseText.contains("udyog aadhaar")) {
            add("Udyam Certificate", 30)
        }
        if (lowercaseText.contains("trade licence") || lowercaseText.contains("trade license") || lowercaseText.contains("certificate of enlistment") || lowercaseText.contains("shop and establishment")) {
            add("Trade License", 30)
        }
        if (lowercaseText.contains("tax invoice") || lowercaseText.contains("gst invoice") || lowercaseText.contains("retail invoice") || (lowercaseText.contains("invoice no") && (lowercaseText.contains("cgst") || lowercaseText.contains("sgst") || lowercaseText.contains("grand total")))) {
            add("Tax Invoice", 26)
        }
        if (lowercaseText.contains("payment receipt") || lowercaseText.contains("acknowledgement receipt") || lowercaseText.contains("cash receipt") || lowercaseText.contains("money receipt")) {
            add("Payment Receipt", 24)
        }

        // ─── 4. Utility Bills, Vehicle, Land, Insurance, Welfare, Medical ───
        if (lowercaseText.contains("electricity bill") || lowercaseText.contains("electric bill") || lowercaseText.contains("energy bill") ||
            lowercaseText.contains("wbsedcl") || Regex("\\b(?:cesc|mseb|bses|uppcl|bescom|tangedco)\\b").containsMatchIn(lowercaseText) || lowercaseText.contains("tata power")) {
            add("Electricity Bill", 28)
        }
        if ((lowercaseText.contains("consumer id") || lowercaseText.contains("consumer no")) &&
            (lowercaseText.contains("meter no") || Regex("\\bkwh\\b").containsMatchIn(lowercaseText) || lowercaseText.contains("units consumed") || lowercaseText.contains("tariff"))) {
            add("Electricity Bill", 18)
        }

        if (lowercaseText.contains("indane") || lowercaseText.contains("bharatgas") || lowercaseText.contains("bharat gas") || lowercaseText.contains("hp gas") || Regex("\\blpg\\b").containsMatchIn(lowercaseText) || lowercaseText.contains("domestic gas")) {
            add("Gas Bill", 26)
        }
        if (lowercaseText.contains("water bill") || lowercaseText.contains("water charges") || lowercaseText.contains("water supply bill") || lowercaseText.contains("jal board")) {
            add("Water Bill", 28)
        }
        if (lowercaseText.contains("broadband bill") || lowercaseText.contains("postpaid bill") || lowercaseText.contains("jiofiber") || lowercaseText.contains("airtel xstream") || lowercaseText.contains("bsnl bill")) {
            add("Broadband Bill", 28)
        }

        if (lowercaseText.contains("pollution under control") || lowercaseText.contains("puc certificate") || lowercaseText.contains("emission test")) {
            add("PUC Certificate", 30)
        }
        if (lowercaseText.contains("traffic challan") || lowercaseText.contains("e-challan") || lowercaseText.contains("echallan") || lowercaseText.contains("violation notice")) {
            add("Traffic Challan", 28)
        }
        if ((lowercaseText.contains("certificate of registration") || lowercaseText.contains("registration certificate")) &&
            (lowercaseText.contains("chassis") || lowercaseText.contains("engine") || lowercaseText.contains("vehicle") || lowercaseText.contains("motor") || lowercaseText.contains("form 23"))) {
            add("Vehicle RC", 28)
        }
        if (lowercaseText.contains("chassis no") && lowercaseText.contains("engine no")) {
            add("Vehicle RC", 24)
        }

        if (lowercaseText.contains("insurance policy") || lowercaseText.contains("policy schedule") || lowercaseText.contains("life insurance") || lowercaseText.contains("motor insurance") || lowercaseText.contains("health insurance") || lowercaseText.contains("lic of india")) {
            add("Insurance Policy", 26)
        }
        if (lowercaseText.contains("policy no") && (lowercaseText.contains("sum insured") || lowercaseText.contains("premium"))) {
            add("Insurance Policy", 18)
        }

        if (lowercaseText.contains("property tax") || lowercaseText.contains("holding tax") || lowercaseText.contains("house tax") || lowercaseText.contains("khajna") || lowercaseText.contains("land revenue receipt")) {
            add("Property Tax Receipt", 28)
        }
        if (lowercaseText.contains("record of rights") || lowercaseText.contains("khatian") || lowercaseText.contains("porcha") || lowercaseText.contains("parcha") ||
            lowercaseText.contains("land and land reforms") || lowercaseText.contains("sale deed") || lowercaseText.contains("conveyance deed") || lowercaseText.contains("gift deed") || lowercaseText.contains("mutation certificate")) {
            add("Land Deed", 26)
        }
        if (lowercaseText.contains("mouza") && (lowercaseText.contains("dag no") || lowercaseText.contains("plot no") || lowercaseText.contains("j.l. no"))) {
            add("Land Deed", 22)
        }

        if (lowercaseText.contains("ayushman bharat") || lowercaseText.contains("pm-jay") || lowercaseText.contains("swasthya sathi") || Regex("\\babha\\b").containsMatchIn(lowercaseText) || lowercaseText.contains("health id") || Regex("\\besic\\b").containsMatchIn(lowercaseText)) {
            add("Health Card", 32)
        }

        if (lowercaseText.contains("e-shram") || lowercaseText.contains("eshram") || lowercaseText.contains("shramik") || lowercaseText.contains("universal account number") || lowercaseText.contains("karma sathi") || Regex("\\bbocw\\b").containsMatchIn(lowercaseText)) {
            add("Labour Card", 32)
        }

        if (lowercaseText.contains("pension payment order") || lowercaseText.contains("ppo no") || lowercaseText.contains("pensioner card") || lowercaseText.contains("old age pension") || lowercaseText.contains("widow pension")) {
            add("Pension Card", 28)
        }
        if (lowercaseText.contains("senior citizen card") || lowercaseText.contains("senior citizen identity")) {
            add("Senior Citizen Card", 28)
        }
        if (lowercaseText.contains("kisan credit card") || lowercaseText.contains("kcc card")) {
            add("Kisan Credit Card", 28)
        }
        if (lowercaseText.contains("bpl certificate") || lowercaseText.contains("below poverty line")) {
            add("BPL Certificate", 28)
        }

        if (lowercaseText.contains("vaccination certificate") || lowercaseText.contains("cowin") || lowercaseText.contains("covid-19 vaccination")) {
            add("Vaccination Certificate", 30)
        }
        if (lowercaseText.contains("medical fitness certificate") || (lowercaseText.contains("fitness certificate") && lowercaseText.contains("medically fit"))) {
            add("Medical Fitness Certificate", 30)
        }
        if (lowercaseText.contains("discharge summary")) {
            add("Discharge Summary", 30)
        }
        if (lowercaseText.contains("hospital bill") || (Regex("\\bipd\\b").containsMatchIn(lowercaseText) && lowercaseText.contains("bill") && lowercaseText.contains("hospital"))) {
            add("Hospital Bill", 28)
        }
        if (lowercaseText.contains("prescription") || (Regex("\\brx\\b").containsMatchIn(lowercaseText) && (lowercaseText.contains("tab.") || lowercaseText.contains("cap.") || lowercaseText.contains("dr.")))) {
            add("Prescription", 26)
        }
        if (lowercaseText.contains("pathology") || lowercaseText.contains("diagnostic") ||
            lowercaseText.contains("laboratory report") || lowercaseText.contains("lab report") || lowercaseText.contains("blood test") ||
            lowercaseText.contains("x-ray report") || lowercaseText.contains("ultrasound") || lowercaseText.contains("mri report") ||
            lowercaseText.contains("clinical notes")) {
            add("Medical Report", 26)
        }
        if (lowercaseText.contains("patient name") && (lowercaseText.contains("dr.") || lowercaseText.contains("hospital") || lowercaseText.contains("clinic") || lowercaseText.contains("mg/dl") || Regex("\\bopd\\b").containsMatchIn(lowercaseText))) {
            add("Medical Report", 20)
        }

        if (lowercaseText.contains("kanyashree") || lowercaseText.contains("lakshmir bhandar") || lowercaseText.contains("rupashree") ||
            lowercaseText.contains("student credit card") || lowercaseText.contains("krishak bandhu") || lowercaseText.contains("pm kisan") || lowercaseText.contains("scholarship") || Regex("\\bsvmcm\\b").containsMatchIn(lowercaseText) || lowercaseText.contains("aikyashree")) {
            add("Scheme Form", 32)
        }

        // ─── 5. Core National Identity Cards ───
        val hasStrongPrimaryDoc = isForm16 || isItrAck ||
            lowercaseText.contains("income certificate") || lowercaseText.contains("caste certificate") ||
            lowercaseText.contains("domicile certificate") || lowercaseText.contains("birth certificate") ||
            lowercaseText.contains("ration card") || lowercaseText.contains("e-shram") || lowercaseText.contains("eshram") ||
            lowercaseText.contains("ayushman bharat") || lowercaseText.contains("swasthya sathi")

        if (Regex("\\b\\d{4}[\\s-]\\d{4}[\\s-]\\d{4}\\b").containsMatchIn(fullText)) add("Aadhaar Card", if (hasStrongPrimaryDoc) 6 else 12)
        if (lowercaseText.contains("aadhaar") || lowercaseText.contains("aadhar") || lowercaseText.contains("adhar")) add("Aadhaar Card", if (hasStrongPrimaryDoc) 6 else 10)
        if (lowercaseText.contains("unique identification") || lowercaseText.contains("uidai")) add("Aadhaar Card", 12)
        if (fullText.contains("आधार") || fullText.contains("আধার")) add("Aadhaar Card", 8)
        if ((lowercaseText.contains("mera aadhaar") || lowercaseText.contains("meri pehchaan") || lowercaseText.contains("enrolment no")) && !lowercaseText.contains("e-shram") && !lowercaseText.contains("eshram")) {
            add("Aadhaar Card", 8)
        }

        if (Regex("\\b[A-Za-z]{5}[0-9]{4}[A-Za-z]\\b").containsMatchIn(fullText)) add("PAN Card", if (hasStrongPrimaryDoc) 6 else 12)
        if (lowercaseText.contains("permanent account number card")) add("PAN Card", 24)
        else if (lowercaseText.contains("permanent account number") || lowercaseText.contains("permanent account")) add("PAN Card", if (hasStrongPrimaryDoc) 8 else 14)
        if (lowercaseText.contains("income tax department")) add("PAN Card", if (hasStrongPrimaryDoc) 6 else 14)
        else if (lowercaseText.contains("income tax")) add("PAN Card", if (hasStrongPrimaryDoc) 4 else 8)

        if (lowercaseText.contains("election commission of india") || lowercaseText.contains("election commission")) add("Voter ID", 16)
        if (lowercaseText.contains("elector photo identity card") || lowercaseText.contains("elector's photo identity")) add("Voter ID", 14)
        if (lowercaseText.contains("voter id") || lowercaseText.contains("voter card") || lowercaseText.contains("elector's name") || lowercaseText.contains("elector name")) add("Voter ID", 12)
        if (Regex("\\b[A-Za-z]{3}[0-9]{7}\\b").containsMatchIn(fullText) || Regex("\\b[A-Za-z]{2}/\\d{2}/\\d{3}/\\d{6}\\b").containsMatchIn(fullText)) add("Voter ID", 8)
        if (fullText.contains("निर्वाचन") || fullText.contains("मतदाता") || fullText.contains("নির্বাচন")) add("Voter ID", 8)

        if (lowercaseText.contains("driving licence") || lowercaseText.contains("driving license")) add("Driving License", 24)
        if (lowercaseText.contains("dl no") || lowercaseText.contains("authorization to drive") || lowercaseText.contains("motor vehicles")) add("Driving License", 12)
        if (lowercaseText.contains("transport department") && (Regex("\\bcov\\b").containsMatchIn(lowercaseText) || Regex("\\blmv\\b").containsMatchIn(lowercaseText) || Regex("\\bmcwg\\b").containsMatchIn(lowercaseText))) add("Driving License", 10)

        if (lowercaseText.contains("republic of india") && lowercaseText.contains("passport")) add("Passport", 26)
        if (lowercaseText.contains("passport no") || Regex("P<[A-Z]{3}[A-Z<]{10,}").containsMatchIn(fullText.replace(" ", ""))) add("Passport", 22)

        if (lowercaseText.contains("ration card") || lowercaseText.contains("smart ration card") || lowercaseText.contains("digital ration card") || lowercaseText.contains("khadya sathi") || lowercaseText.contains("khadyasathi")) add("Ration Card", 30)
        if (lowercaseText.contains("department of food") || lowercaseText.contains("food and civil supplies") || lowercaseText.contains("rksy") || (Regex("\\baay\\b").containsMatchIn(lowercaseText) && Regex("\\bnfsa\\b").containsMatchIn(lowercaseText))) add("Ration Card", 14)

        if ((lowercaseText.contains("student id") || lowercaseText.contains("employee id") || lowercaseText.contains("identity card")) &&
            !lowercaseText.contains("election") && !lowercaseText.contains("elector")) {
            add("ID Card", 16)
        }

        val bestMatch = scores.maxByOrNull { it.value }
        if (bestMatch != null && bestMatch.value >= 6) {
            return bestMatch.key
        }

        // ─── 6. Universal Smart Document-Title Auto-Detector ───
        // For any rare, regional, corporate, or custom document not hardcoded above,
        // automatically extract the real document heading (e.g. "Fire Safety Certificate",
        // "Allotment Letter", "Solvency Certificate", "Water Connection Form").
        return detectGenericDocumentTitle(fullText) ?: "Document"
    }

    /**
     * Extracts a clean 2–4 word document category title from top header lines when a scanned
     * document is not one of the 55+ built-in categories.
     */
    internal fun detectGenericDocumentTitle(fullText: String): String? {
        val headwords = setOf(
            "certificate", "card", "letter", "bill", "receipt", "invoice", "statement",
            "agreement", "deed", "license", "licence", "notice", "order", "permit",
            "slip", "pass", "report", "application", "form", "voucher", "challan",
            "policy", "summary", "acknowledgement", "acknowledgment", "registration",
            "contract", "ticket", "transcript", "passbook", "memo", "quotation", "estimate"
        )
        val headerNoise = setOf(
            "government", "govt", "india", "department", "ministry", "office", "district",
            "state", "west", "bengal", "municipal", "municipality", "panchayat", "board",
            "authority", "republic", "date", "dated", "ref", "no", "number", "to", "from",
            "subject", "sir", "madam", "dear", "copy", "original", "duplicate"
        )

        val lines = fullText.split("\n").map { it.trim() }.filter { it.isNotEmpty() }.take(14)
        val titlePattern = Regex(
            "(?i)\\b((?:[A-Za-z&/-]+\\s+){0,3}(?:certificate|card|letter|bill|receipt|invoice|statement|agreement|deed|licen[cs]e|notice|order|permit|slip|pass|report|application|form|voucher|challan|policy|summary|acknowledg(?:e)?ment|registration|contract|ticket|transcript|passbook|memo|quotation|estimate))\\b"
        )

        for (line in lines) {
            if (line.length > 68 || line.any { it.isDigit() }) continue
            val low = line.lowercase()
            if (low.contains("this is to certify") || low.contains("certified that") || low.contains("please ") || low.contains("hereby")) {
                continue
            }
            val match = titlePattern.find(line) ?: continue
            val rawPhrase = match.groupValues[1]
                .replace(Regex("[^A-Za-z\\s-]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            val words = rawPhrase.split(" ")
                .filter { it.isNotBlank() }
                .dropWhile { it.lowercase() in setOf("of", "the", "for", "a", "an", "and", "to", "in", "by", "cum") }

            if (words.size in 2..4 && words.last().lowercase() in headwords) {
                val meaningfulPrefix = words.dropLast(1).any { it.lowercase() !in headerNoise && it.length >= 2 }
                if (meaningfulPrefix) {
                    return words.joinToString(" ") { w ->
                        if (w.length <= 3 && w.equals(w.uppercase(), ignoreCase = false) && w.all { it.isLetter() }) {
                            w.uppercase()
                        } else {
                            w.lowercase().replaceFirstChar { it.titlecase() }
                        }
                    }
                }
            }
        }
        return null
    }

    private fun extractPersonName(fullText: String, lines: List<String>, documentType: String): String {
        var foundName = ""

        // ─── LAYER 1: PASSPORT (ICAO MRZ + Given Name / Surname Combiner) ───
        if (documentType == "Passport" || Regex("P<[A-Z]{3}[A-Z<]{10,}").containsMatchIn(fullText.replace(" ", ""))) {
            val mrzPattern = Regex("P<[A-Z]{3}([A-Z]+(?:<[A-Z]+)*)<<([A-Z<]+)")
            val mrzMatch = lines.firstNotNullOfOrNull { mrzPattern.find(it.replace(" ", "")) }
                ?: mrzPattern.find(fullText.replace(Regex("\\s+"), ""))
            if (mrzMatch != null) {
                val surname = mrzMatch.groupValues[1].replace("<", " ").trim()
                val givenNames = mrzMatch.groupValues[2].split("<").filter { it.isNotBlank() }.joinToString(" ").trim()
                val combined = "$givenNames $surname".trim()
                if (isValidLatinName(combined) && !isBlacklistedLine(combined)) {
                    return combined
                }
            }
            var surname = ""
            var givenName = ""
            for (i in lines.indices) {
                val low = lines[i].lowercase()
                if (low.contains("surname") && !low.contains("given")) {
                    val after = cleanCandidateName(lines[i].substringAfterLast("surname", lines[i].substringAfterLast("Surname", "")))
                    if (isValidLatinName(after) && !isBlacklistedLine(after)) {
                        surname = after
                    } else if (i + 1 < lines.size) {
                        val next = cleanCandidateName(lines[i + 1])
                        if (isValidLatinName(next) && !isBlacklistedLine(next)) surname = next
                    }
                } else if (low.contains("given name")) {
                    val after = cleanCandidateName(lines[i].substringAfterLast("name(s)", lines[i].substringAfterLast("name", "")))
                    if (isValidLatinName(after) && !isBlacklistedLine(after)) {
                        givenName = after
                    } else if (i + 1 < lines.size) {
                        val next = cleanCandidateName(lines[i + 1])
                        if (isValidLatinName(next) && !isBlacklistedLine(next)) givenName = next
                    }
                }
            }
            val combined = listOf(givenName, surname).filter { it.isNotBlank() }.joinToString(" ").trim()
            if (isValidLatinName(combined) && !isBlacklistedLine(combined)) {
                return combined
            }
        }

        // ─── LAYER 2: CERTIFICATE SENTENCE-STYLE PATTERNS ───
        // Matches: "This is to certify that Sri/Smt/Kumari RAHUL DAS, son/daughter/wife of..."
        //          "Certified that SUBHOJIT PAUL residing at..."
        //          "Awarded to ANANYA ROY..."
        val joinedFlat = lines.joinToString(" ")
        val sentencePatterns = listOf(
            Regex(
                "(?:this\\s+is\\s+to\\s+certify\\s+that|it\\s+is\\s+(?:hereby\\s+)?certified\\s+that|hereby\\s+certif(?:y|ies)\\s+that|certified\\s+that)\\s+(?:(?:shri|smt|sri|kumari|km|mr|mrs|ms|miss|dr|late)\\.?\\s+)*([A-Za-z][A-Za-z.'\\s-]{2,42}?)(?=\\s*(?:,|\\b(?:son|daughter|wife|husband|child|ward|s/o|d/o|w/o|c/o|r/o|p/o|p/s|residing|resident|permanent|of\\s+village|of\\s+vill|village|vill|dist|district|block|bearing|roll|aged|born|who|has|have|having|whose|is|was|belongs|belonging|holding|studying|working|employed|under|with)\\b|$))",
                RegexOption.IGNORE_CASE
            ),
            Regex(
                "(?:awarded\\s+to|conferred\\s+upon|presented\\s+to)\\s+(?:(?:shri|smt|sri|kumari|km|mr|mrs|ms|miss|dr)\\.?\\s+)*([A-Za-z][A-Za-z.'\\s-]{2,42}?)(?=\\s*(?:,|\\b(?:son|daughter|wife|s/o|d/o|w/o|r/o|bearing|roll|who|has|having|for|on|in)\\b|$))",
                RegexOption.IGNORE_CASE
            )
        )
        for (pattern in sentencePatterns) {
            val match = pattern.find(joinedFlat)
            if (match != null) {
                val candidate = cleanCandidateName(match.groupValues[1])
                if (isValidLatinName(candidate) && !isBlacklistedLine(candidate)) {
                    return candidate
                }
            }
        }

        // ─── LAYER 3: VOTER ID (Old & New EPIC Layouts) ───
        if (documentType == "Voter ID") {
            foundName = extractByIndicators(
                lines = lines,
                indicators = listOf("elector's name", "elector name", "electors name", "name"),
                maxLookahead = 3,
                stopKeywords = listOf("sex", "age", "date of birth", "dob", "gender")
            )
            if (foundName.isNotEmpty()) return foundName
        }

        // ─── LAYER 4: PAN CARD (Labeled & Unlabeled Positional Layouts) ───
        if (documentType == "PAN Card") {
            foundName = extractByIndicators(
                lines = lines,
                indicators = listOf("name"),
                maxLookahead = 2,
                stopKeywords = listOf("date of birth", "dob", "father")
            )
            if (foundName.isNotEmpty()) return foundName

            val candidateNames = mutableListOf<String>()
            for (line in lines) {
                val low = line.lowercase()
                if (low.contains("date of birth") || Regex("\\b\\d{2}[/-]\\d{2}[/-]\\d{4}\\b").containsMatchIn(line)) {
                    break
                }
                if (low.contains("permanent account") || low.contains("income tax") || line.any { it.isDigit() }) {
                    continue
                }
                val cleaned = cleanCandidateName(line)
                if (isValidLatinName(cleaned) && !isBlacklistedLine(cleaned) && !isNonPersonLabelLine(low)) {
                    candidateNames.add(cleaned)
                }
            }
            if (candidateNames.isNotEmpty()) return candidateNames.first()
        }

        // ─── LAYER 5: AADHAAR CARD (Bilingual English Line Above DOB / YOB / S/O) ───
        if (documentType == "Aadhaar Card") {
            // Pass 5a: Same-line or lookback from explicit DOB / YOB label
            for (i in lines.indices) {
                val lineLower = lines[i].lowercase()
                val isExplicitDob = Regex("\\b(?:dob|yob)\\b").containsMatchIn(lineLower) ||
                    lineLower.contains("date of birth") ||
                    lineLower.contains("year of birth")
                if (isExplicitDob) {
                    for (up in 1..3) {
                        if (i - up >= 0) {
                            val prevLine = lines[i - up]
                            if (isNonPersonLabelLine(prevLine.lowercase())) continue
                            val candidate = cleanCandidateName(prevLine)
                            if (isValidLatinName(candidate) && !isBlacklistedLine(candidate)) {
                                return candidate
                            }
                        }
                    }
                }
            }
            // Pass 5b: S/O / D/O / W/O / C/O anchor (handles both inline "Rahul Sharma S/O ..." and preceding line)
            for (i in lines.indices) {
                val lineLower = lines[i].lowercase()
                if (Regex("\\b(?:s/o|d/o|w/o|c/o)\\b").containsMatchIn(lineLower)) {
                    val inlineCandidate = cleanCandidateName(lines[i])
                    if (isValidLatinName(inlineCandidate) && !isBlacklistedLine(inlineCandidate)) {
                        return inlineCandidate
                    }
                    for (up in 1..2) {
                        if (i - up >= 0) {
                            val prevLine = lines[i - up]
                            val prevLower = prevLine.lowercase()
                            if (prevLower.contains("address")) break
                            if (isNonPersonLabelLine(prevLower)) continue
                            val candidate = cleanCandidateName(prevLine)
                            if (isValidLatinName(candidate) && !isBlacklistedLine(candidate)) {
                                return candidate
                            }
                        }
                    }
                }
            }
            // Pass 5c: Bare DD/MM/YYYY date line (ignoring download/issue/print/valid metadata dates)
            for (i in lines.indices) {
                val lineLower = lines[i].lowercase()
                val isNonDobDate = lineLower.contains("download") || lineLower.contains("issue") ||
                    lineLower.contains("print") || lineLower.contains("valid") ||
                    lineLower.contains("generated") || lineLower.contains("updated")
                if (!isNonDobDate && Regex("\\b\\d{2}/\\d{2}/\\d{4}\\b").containsMatchIn(lines[i])) {
                    for (up in 1..3) {
                        if (i - up >= 0) {
                            val prevLine = lines[i - up]
                            if (isNonPersonLabelLine(prevLine.lowercase())) continue
                            val candidate = cleanCandidateName(prevLine)
                            if (isValidLatinName(candidate) && !isBlacklistedLine(candidate)) {
                                return candidate
                            }
                        }
                    }
                }
            }
        }

        // ─── LAYER 6: DOCUMENT-PRIORITY LABELED SEARCH (Bank, Medical, Bills, RC, Academic, Govt Forms) ───
        val priorityIndicators = when (documentType) {
            "Bank Passbook", "Bank Statement", "Cancelled Cheque", "FD Receipt", "Loan Statement" -> listOf(
                "account holder's name", "account holder name", "name of account holder",
                "a/c holder's name", "a/c holder name", "a/c holder", "account holder",
                "customer name", "depositor name", "borrower name", "holder name", "name"
            )
            "Medical Report", "Prescription", "Discharge Summary", "Hospital Bill", "Medical Fitness Certificate" -> listOf(
                "patient's name", "patient name", "name of patient", "name of the patient",
                "pt. name", "pt name", "name"
            )
            "Vaccination Certificate" -> listOf(
                "beneficiary name", "beneficiary's name", "name of beneficiary", "name"
            )
            "Vehicle RC", "PUC Certificate", "Traffic Challan" -> listOf(
                "registered owner's name", "registered owner", "owner's name", "owner name", "name of owner", "name"
            )
            "Electricity Bill", "Gas Bill", "Water Bill", "Broadband Bill" -> listOf(
                "consumer's name", "consumer name", "name of consumer", "customer name",
                "subscriber name", "billing name", "name"
            )
            "Marksheet", "Admit Card", "Transfer Certificate", "Migration Certificate",
            "Passing Certificate", "Character Certificate", "Bonafide Certificate", "Registration Certificate" -> listOf(
                "name of the candidate", "name of candidate", "candidate's name", "candidate name",
                "name of the student", "name of student", "student's name", "student name",
                "name of examinee", "examinee's name", "examinee name",
                "name of pupil", "pupil's name", "scholar's name", "full name", "name"
            )
            "Salary Slip", "Form 16", "PF Passbook", "Offer Letter", "Appointment Letter",
            "Relieving Letter", "Experience Certificate" -> listOf(
                "employee's name", "employee name", "name of employee", "name of the employee",
                "emp name", "emp. name", "candidate name", "member name", "dear", "name"
            )
            "ITR Acknowledgement", "GST Certificate", "Udyam Certificate", "Trade License" -> listOf(
                "legal name", "name of assessee", "assessee name", "taxpayer name",
                "proprietor name", "proprietor's name", "applicant name", "name"
            )
            "Tax Invoice", "Payment Receipt", "Fee Receipt" -> listOf(
                "billed to", "bill to", "buyer's name", "buyer name", "customer name",
                "received from", "student name", "party name", "name"
            )
            "Rent Agreement" -> listOf(
                "tenant's name", "tenant name", "name of tenant", "lessee name", "name"
            )
            "Marriage Certificate" -> listOf(
                "name of bridegroom", "bridegroom's name", "groom's name", "groom name",
                "name of bride", "bride's name", "bride name", "name"
            )
            "Birth Certificate" -> listOf(
                "name of child", "child's name", "child name", "name"
            )
            "Death Certificate" -> listOf(
                "name of deceased", "deceased's name", "deceased name", "name"
            )
            "Land Deed", "Property Tax Receipt" -> listOf(
                "name of raiyat", "name of the raiyat", "raiyat's name", "raiyat name",
                "name of owner", "owner's name", "owner name", "assessee name",
                "name of purchaser", "name of buyer", "name of applicant", "name"
            )
            "Insurance Policy" -> listOf(
                "name of life assured", "life assured", "insured's name", "insured name",
                "policyholder's name", "policyholder name", "policy holder's name", "policy holder name",
                "proposer's name", "proposer name", "name of insured", "name"
            )
            "Ration Card", "Pension Card", "Senior Citizen Card", "Kisan Credit Card" -> listOf(
                "head of family", "cardholder's name", "cardholder name", "card holder's name", "card holder name",
                "beneficiary's name", "beneficiary name", "pensioner's name", "pensioner name",
                "member's name", "member name", "holder's name", "holder name", "name"
            )
            "Health Card", "Labour Card", "Disability Certificate", "BPL Certificate",
            "Caste Certificate", "Income Certificate", "Domicile Certificate", "EWS Certificate",
            "NCL Certificate", "Scheme Form", "Driving License" -> listOf(
                "beneficiary's name", "beneficiary name", "name of beneficiary",
                "applicant's name", "applicant name", "name of applicant",
                "disabled person name", "name of person with disability",
                "worker name", "member name", "holder's name", "holder name", "full name", "name"
            )
            else -> emptyList()
        }

        if (priorityIndicators.isNotEmpty()) {
            foundName = extractByIndicators(lines, priorityIndicators, maxLookahead = 2)
            if (foundName.isNotEmpty()) return foundName
        }

        // ─── LAYER 7: UNIVERSAL LABELED FIELD SEARCH ───
        val universalIndicators = listOf(
            "applicant's name", "applicant name", "name of applicant", "name of the applicant",
            "beneficiary's name", "beneficiary name", "name of beneficiary",
            "account holder's name", "account holder name", "a/c holder", "customer name",
            "consumer name", "subscriber name", "patient name", "owner's name", "owner name",
            "insured name", "policyholder name", "policy holder name", "life assured",
            "name of raiyat", "raiyat's name", "raiyat name",
            "member name", "worker name", "employee's name", "employee name", "emp name", "head of family",
            "legal name", "proprietor name", "assessee name", "taxpayer name",
            "buyer name", "billed to", "bill to", "received from", "tenant name", "lessee name",
            "elector's name", "elector name", "card holder's name", "card holder name", "cardholder name",
            "holder's name", "holder name", "name of holder", "candidate's name", "name of candidate",
            "student's name", "student name", "name of child", "child's name", "name of deceased",
            "full name", "given name(s)", "given name", "name"
        )
        foundName = extractByIndicators(lines, universalIndicators, maxLookahead = 2)
        if (foundName.isNotEmpty()) return foundName

        // ─── LAYER 8: POSITIONAL CLEAN-NAME FALLBACK ───
        for (line in lines) {
            val low = line.lowercase()
            if (isNonPersonLabelLine(low)) continue
            val cleaned = cleanCandidateName(line)
            val words = cleaned.split("\\s+".toRegex()).filter { it.isNotBlank() }
            if (words.size in 2..4 && cleaned.length in 5..36) {
                if (isValidLatinName(cleaned) && !isBlacklistedLine(cleaned)) {
                    return cleaned
                }
            }
        }

        return ""
    }

    private fun extractByIndicators(
        lines: List<String>,
        indicators: List<String>,
        maxLookahead: Int = 2,
        stopKeywords: List<String> = emptyList()
    ): String {
        val specificIndicators = indicators.filter { it != "name" && it != "dear" }
        val genericIndicators = indicators.filter { it == "name" || it == "dear" }

        for (passIndicators in listOf(specificIndicators, genericIndicators)) {
            if (passIndicators.isEmpty()) continue
            for (i in lines.indices) {
                val lineLower = lines[i].lowercase()
                for (ind in passIndicators) {
                    val indEsc = Regex.escape(ind)
                    val boundaryPattern = when {
                        ind.length >= 9 -> Regex("(?:^|\\b)$indEsc(?:\\b|\\s*[:\\-=।.])")
                        else -> Regex("(?:^|\\b)$indEsc(?:\\s*[:\\-=।.\\)]|\\s+|$)")
                    }
                    val matchResult = boundaryPattern.find(lineLower) ?: continue
                    val idx = matchResult.range.first

                    // If line has a parent/institution label BEFORE the matched indicator (e.g. "Father's Name:"
                    // or "School Name:" where generic "name" matches suffix), reject that indicator hit!
                    val prefixAndMatched = lineLower.substring(0, (idx + ind.length).coerceAtMost(lineLower.length))
                    val windowStart = (idx - 22).coerceAtLeast(0)
                    val surroundingLabel = lineLower.substring(windowStart, (idx + ind.length).coerceAtMost(lineLower.length))
                    if (isNonPersonLabelLine(prefixAndMatched) || isNonPersonLabelLine(surroundingLabel)) {
                        continue
                    }

                    // Skip trailing lookback match if line itself is purely an institutional/relative field
                    val isBilingualEndLabel = idx + ind.length >= lineLower.length - 1 ||
                        lineLower.substring(idx + ind.length).trim(' ', ':', '-', '=', '|', '।', '.').isEmpty()

                    if (!isBilingualEndLabel) {
                        val afterInd = cleanCandidateName(lines[i].substring(idx + ind.length))
                        if (isValidLatinName(afterInd) && !isBlacklistedLine(afterInd)) {
                            return afterInd
                        }
                    }

                    // Multi-line label -> look ahead 1..maxLookahead lines (only if the current line wasn't polluted)
                    for (offset in 1..maxLookahead) {
                        if (i + offset >= lines.size) break
                        val nextLine = lines[i + offset]
                        val nextLower = nextLine.lowercase()
                        if (isNonPersonLabelLine(nextLower) || stopKeywords.any { nextLower.contains(it) }) {
                            break
                        }
                        val candidate = cleanCandidateName(nextLine)
                        if (isValidLatinName(candidate) && !isBlacklistedLine(candidate)) {
                            return candidate
                        }
                    }
                }
            }
        }
        return ""
    }

    /**
     * Returns true if the line belongs to a parent/relative, doctor, institution, school, bank,
     * or geographic label — NEVER the primary person's name.
     */
    internal fun isNonPersonLabelLine(lineLower: String): Boolean {
        if (lineLower.contains("father") ||
            lineLower.contains("mother") ||
            lineLower.contains("husband") ||
            lineLower.contains("spouse") ||
            lineLower.contains("wife") ||
            lineLower.contains("guardian") ||
            lineLower.contains("nominee") ||
            lineLower.contains("relation") ||
            lineLower.contains("care of") ||
            Regex("\\b(?:s/o|d/o|w/o|c/o|s/w/d)\\b").containsMatchIn(lineLower)
        ) {
            return true
        }
        // Reject institutional, location, or product "Name" fields (e.g. "School Name: XYZ", "Maker's Name: Honda")
        val nonPersonNameFields = listOf(
            "school name", "name of school", "name of the school",
            "college name", "name of college", "name of the college",
            "institute name", "institution name", "name of institute", "name of institution",
            "university name", "board name", "exam name", "examination name", "course name", "subject name", "paper name", "post name",
            "centre name", "center name", "venue name", "exam centre", "exam center",
            "bank name", "name of bank", "branch name", "name of branch",
            "hospital name", "clinic name", "lab name", "doctor name", "ref by", "ref. by", "referred by", "consultant",
            "company name", "employer name", "firm name", "business name", "trade name", "shop name", "store name", "office name", "department name",
            "maker's name", "maker name", "manufacturer name", "model name", "vehicle name",
            "plan name", "policy name", "scheme name", "product name", "item name",
            "district name", "block name", "village name", "ward name", "town name", "city name", "taluk name", "tehsil name",
            "sub-division", "constituency name", "polling station", "panchayat name", "municipality name",
            "police station", "post office", "state name", "country name",
            "dealer name", "distributor name", "agency name", "vendor name", "seller name", "supplier name", "surname"
        )
        return nonPersonNameFields.any { lineLower.contains(it) }
    }

    internal fun cleanCandidateName(raw: String): String {
        var s = raw.trim(':', '-', ' ', '=', '|', '।', '.', ',', '/', ';', '_')
        val labelRegex = Regex(
            "^(?:applicant'?s?\\s*name|beneficiary'?s?\\s*name|account\\s*holder'?s?\\s*name|a/c\\s*holder'?s?\\s*name|a/c\\s*holder|account\\s*holder|customer'?s?\\s*name|consumer'?s?\\s*name|subscriber'?s?\\s*name|patient'?s?\\s*name|owner'?s?\\s*name|registered\\s*owner|raiyat'?s?\\s*name|elector'?s?\\s*name|card\\s*holder'?s?\\s*name|cardholder'?s?\\s*name|holder'?s?\\s*name|employee'?s?\\s*name|emp\\.?\\s*name|buyer'?s?\\s*name|billed\\s*to|bill\\s*to|received\\s*from|tenant'?s?\\s*name|lessee'?s?\\s*name|legal\\s*name|proprietor'?s?\\s*name|assessee'?s?\\s*name|taxpayer'?s?\\s*name|insured'?s?\\s*name|policy\\s*holder'?s?\\s*name|policyholder'?s?\\s*name|proposer'?s?\\s*name|life\\s*assured|head\\s*of\\s*family|bridegroom'?s?\\s*name|groom'?s?\\s*name|bride'?s?\\s*name|dear|name\\s*of\\s*(?:the\\s*)?(?:holder|candidate|student|child|applicant|beneficiary|patient|owner|consumer|deceased|raiyat|employee|tenant|bridegroom|bride|assessee|insured|life\\s*assured|account\\s*holder)|candidate'?s?\\s*name|student'?s?\\s*name|child'?s?\\s*name|deceased'?s?\\s*name|full\\s*name|given\\s*name(?:\\(s\\))?|surname|name)\\s*[:\\-=|।.]*\\s*",
            RegexOption.IGNORE_CASE
        )
        s = s.replace(labelRegex, "").trim(':', '-', ' ', '=', '|', '।', '.', ',', '/', ';', '_')

        val trailingColumnRegex = Regex(
            "\\b(?:gender|sex|male|female|transgender|date\\s*of\\s*birth|dob|yob|place\\s*of\\s*birth|age|blood\\s*group|nationality|religion|caste|certificate\\s*no|registration\\s*no|reg\\s*no|roll\\s*no|account\\s*no|a/c\\s*no|ifsc|epic|aadhaar|aadhar|pan\\s*no|mobile|phone|father'?s?\\s*name|mother'?s?\\s*name|husband'?s?\\s*name|spouse'?s?\\s*name|guardian'?s?\\s*name|nominee'?s?\\s*name|s/o|d/o|w/o|c/o|s/w/d)\\b.*$",
            RegexOption.IGNORE_CASE
        )
        s = s.replace(trailingColumnRegex, "").trim(':', '-', ' ', '=', '|', '।', '.', ',', '/', ';', '_')

        // Reject alphanumeric ID codes (PAN like ABCDE1234F, EPIC like WBX4591203, RC, IFSC, dates, etc.)
        // BEFORE stripping non-letters so ID codes are never turned into fake person names.
        if (s.any { it.isDigit() }) return ""

        // Strip common Indian honorific titles (keep Md / Sk / Mohd as real parts of Indian names)
        val titleRegex = Regex("^(?:shri|smt|sri|kumari|km|mr|mrs|ms|miss|dr|prof|late)\\.?\\s+", RegexOption.IGNORE_CASE)
        s = s.replace(titleRegex, "").trim()

        s = s.replace(Regex("[^a-zA-Z\\s]"), " ").replace(Regex("\\s+"), " ").trim()
        return s
    }

    fun sanitizePersonName(detectedName: String): String {
        var cleaned = detectedName.trim()
        if (cleaned.isEmpty() || cleaned.equals("unknown", ignoreCase = true)) {
            return "Unknown"
        }

        cleaned = cleanCandidateName(cleaned)
        val nameLower = cleaned.lowercase()
        if (nameLower.isEmpty() || nameLower == "unknown") {
            return "Unknown"
        }

        if (isBlacklistedLine(cleaned)) {
            return "Unknown"
        }

        if (!isValidLatinName(cleaned)) return "Unknown"

        val words = cleaned.split("\\s+".toRegex()).filter { it.isNotBlank() }
        if (words.isEmpty() || words.size > 5) return "Unknown"
        if (cleaned.length <= 2) return "Unknown"

        return words.joinToString(" ") { word ->
            word.lowercase().replaceFirstChar { c -> c.titlecase() }
        }
    }

    /**
     * Normalizes a document type string cleanly WITHOUT allowing secondary references
     * (like an Aadhaar number printed on an Income Certificate) to overwrite a stronger document title.
     */
    fun sanitizeDocumentType(detectedType: String, keywordText: String = ""): String {
        val rawType = detectedType.trim()
        val typeLower = rawType.lowercase()

        // If we already have a specific known canonical type, preserve it directly!
        val knownCanonicalTypes = listOf(
            "Birth Certificate", "Death Certificate", "Marriage Certificate", "Legal Heir Certificate",
            "Caste Certificate", "Income Certificate", "Domicile Certificate", "EWS Certificate",
            "NCL Certificate", "Disability Certificate", "Police Verification", "Affidavit",
            "Power of Attorney", "Rent Agreement", "NOC Certificate", "BPL Certificate",
            "Admit Card", "Transfer Certificate", "Migration Certificate", "Character Certificate",
            "Bonafide Certificate", "Registration Certificate", "Fee Receipt",
            "Marksheet", "Passing Certificate", "Resume", "Experience Certificate",
            "Offer Letter", "Appointment Letter", "Relieving Letter", "Salary Slip",
            "Bank Passbook", "Bank Statement", "Cancelled Cheque", "FD Receipt", "Loan Statement",
            "PF Passbook", "Form 16", "ITR Acknowledgement", "GST Certificate", "Udyam Certificate",
            "Trade License", "Tax Invoice", "Payment Receipt",
            "Electricity Bill", "Gas Bill", "Water Bill", "Broadband Bill",
            "Vehicle RC", "PUC Certificate", "Traffic Challan",
            "Insurance Policy", "Land Deed", "Property Tax Receipt",
            "Health Card", "Labour Card", "Pension Card", "Senior Citizen Card", "Kisan Credit Card",
            "Vaccination Certificate", "Medical Fitness Certificate", "Discharge Summary",
            "Hospital Bill", "Prescription", "Medical Report", "Scheme Form",
            "Aadhaar Card", "PAN Card", "Voter ID", "Driving License", "Passport", "Ration Card", "ID Card"
        )
        knownCanonicalTypes.firstOrNull { it.equals(rawType, ignoreCase = true) }?.let { return it }

        // If keywordText is provided and detectedType is generic ("Document" / "Unknown" / empty), run weighted classifier!
        if (keywordText.isNotBlank() && (typeLower.isEmpty() || typeLower == "document" || typeLower == "unknown" || typeLower == "general")) {
            return classifyDocumentType(keywordText)
        }

        // Preserve any custom/auto-detected multi-word document title (e.g. "Fire Safety Certificate", "Allotment Letter")
        // without accidentally overwriting it with a narrow ID alias!
        val specificHeadwordRegex = Regex(
            "(?i)\\b(?:certificate|letter|bill|receipt|invoice|statement|agreement|deed|notice|order|permit|slip|report|application|form|voucher|challan|policy|summary|acknowledg(?:e)?ment|registration|contract|ticket|transcript)\\b"
        )
        if (specificHeadwordRegex.containsMatchIn(rawType) && rawType.split(" ").size >= 2) {
            return rawType.split(" ").filter { it.isNotBlank() }
                .joinToString(" ") { w ->
                    if (w.length <= 3 && w == w.uppercase() && w.all { it.isLetter() }) w else w.replaceFirstChar { c -> c.uppercase() }
                }
        }

        // Normalize AI/external short aliases with safe word-boundary checks
        return when {
            typeLower.contains("birth") -> "Birth Certificate"
            typeLower.contains("death") -> "Death Certificate"
            typeLower.contains("marriage") -> "Marriage Certificate"
            typeLower.contains("caste") || typeLower.contains("sc/st") || typeLower.contains("obc") -> "Caste Certificate"
            typeLower.contains("income") && !typeLower.contains("tax") -> "Income Certificate"
            typeLower.contains("domicile") || typeLower.contains("resident") -> "Domicile Certificate"
            typeLower.contains("ews") -> "EWS Certificate"
            typeLower.contains("ncl") || typeLower.contains("non-creamy") -> "NCL Certificate"
            typeLower.contains("disability") || typeLower.contains("udid") -> "Disability Certificate"
            typeLower.contains("admit") || typeLower.contains("hall ticket") -> "Admit Card"
            typeLower.contains("migration") -> "Migration Certificate"
            typeLower.contains("transfer") || typeLower.contains("leaving") -> "Transfer Certificate"
            typeLower.contains("character") -> "Character Certificate"
            typeLower.contains("bonafide") -> "Bonafide Certificate"
            typeLower.contains("marksheet") || typeLower.contains("mark sheet") || typeLower.contains("grade card") -> "Marksheet"
            typeLower.contains("passing") || typeLower.contains("provisional") || typeLower.contains("degree") -> "Passing Certificate"
            typeLower.contains("salary") || typeLower.contains("payslip") -> "Salary Slip"
            typeLower.contains("resume") || typeLower.contains("curriculum vitae") -> "Resume"
            typeLower.contains("passbook") -> "Bank Passbook"
            typeLower.contains("bank statement") || typeLower.contains("account statement") -> "Bank Statement"
            typeLower.contains("cheque") || typeLower.contains("check") -> "Cancelled Cheque"
            typeLower.contains("gst") -> "GST Certificate"
            typeLower.contains("udyam") || typeLower.contains("msme") -> "Udyam Certificate"
            typeLower.contains("trade") -> "Trade License"
            typeLower.contains("invoice") -> "Tax Invoice"
            typeLower.contains("electricity") || typeLower.contains("electric bill") -> "Electricity Bill"
            typeLower.contains("gas") || typeLower.contains("lpg") -> "Gas Bill"
            typeLower.contains("water") -> "Water Bill"
            typeLower.contains("broadband") -> "Broadband Bill"
            typeLower.contains("puc") -> "PUC Certificate"
            typeLower.contains("challan") -> "Traffic Challan"
            typeLower.contains("vehicle") || Regex("\\brc\\b").containsMatchIn(typeLower) -> "Vehicle RC"
            typeLower.contains("insurance") -> "Insurance Policy"
            typeLower.contains("rent") || typeLower.contains("lease") -> "Rent Agreement"
            typeLower.contains("affidavit") -> "Affidavit"
            typeLower.contains("khatian") || typeLower.contains("porcha") || typeLower.contains("parcha") || typeLower.contains("land") || typeLower.contains("deed") -> "Land Deed"
            typeLower.contains("ayushman") || typeLower.contains("swasthya") || typeLower.contains("health") -> "Health Card"
            typeLower.contains("shram") || typeLower.contains("labour") || typeLower.contains("labor") -> "Labour Card"
            typeLower.contains("pension") || typeLower.contains("ppo") -> "Pension Card"
            typeLower.contains("vaccination") || typeLower.contains("cowin") -> "Vaccination Certificate"
            typeLower.contains("discharge") -> "Discharge Summary"
            typeLower.contains("prescription") -> "Prescription"
            typeLower.contains("medical") || typeLower.contains("pathology") || typeLower.contains("lab report") -> "Medical Report"
            typeLower.contains("form 16") || typeLower.contains("form no. 16") -> "Form 16"
            Regex("\\bitr\\b").containsMatchIn(typeLower) || typeLower.contains("income tax return") -> "ITR Acknowledgement"
            typeLower.contains("aadhaar") || typeLower.contains("aadhar") || typeLower.contains("uidai") -> "Aadhaar Card"
            Regex("\\bpan\\b").containsMatchIn(typeLower) || typeLower.contains("permanent account") || typeLower.contains("income tax") -> "PAN Card"
            typeLower.contains("passport") -> "Passport"
            typeLower.contains("driving") || typeLower.contains("licence") || typeLower.contains("license") -> "Driving License"
            typeLower.contains("voter") || typeLower.contains("election") || typeLower.contains("elector") || typeLower.contains("epic") -> "Voter ID"
            typeLower.contains("ration") -> "Ration Card"
            typeLower.contains("identity") || Regex("\\bid\\s*card\\b").containsMatchIn(typeLower) -> "ID Card"
            else -> rawType.split(" ").filter { it.isNotBlank() }
                .joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }
                .ifEmpty { "Document" }
        }
    }

    internal fun isBlacklistedLine(line: String): Boolean {
        val lower = line.lowercase().trim()
        if (lower.length < 3) return true
        val blacklists = listOf(
            "government", "govt", "india", "income", "tax", "permanent", "department", "election", "commission",
            "signature", "card", "cardholder", "father", "mother", "husband", "spouse", "guardian", "nominee",
            "address", "photo", "photograph", "licence", "license", "republic", "citizen", "national",
            "state", "district", "union", "authority", "unique", "identification", "school", "college", "university",
            "institute", "institution", "academy", "vidyalaya", "board", "council", "voter", "birth", "death", "date", "no",
            "delhi", "mumbai", "kolkata", "chennai", "bengaluru", "hyderabad", "road", "street", "lane", "floor", "house", "flat",
            "office", "officer", "magistrate", "tehsildar", "registrar", "divisional", "panchayat", "municipality", "block", "post", "bazar", "nagar",
            "city", "town", "village", "taluk", "tehsil", "dist", "pin", "code", "phone", "mobile", "tel", "email", "web", "site",
            "issue", "issued", "expiry", "holder", "assembly", "elector", "marksheet", "certificate", "certify", "certified",
            "examined", "examination", "secondary", "higher", "subject", "roll", "marks", "grades", "division", "result", "passed",
            "uidai", "aadhaar", "aadhar", "mera", "pehchaan", "sex", "male", "female", "transgender", "gender", "age", "dob", "yob", "blood", "group",
            "valid", "till", "from", "non", "transport", "enrolment", "download", "virtual", "vid", "epic",
            "bank", "branch", "savings", "account", "statement", "passbook", "cheque", "ifsc", "micr", "balance", "rupees", "credit", "debit",
            "electricity", "consumer", "meter", "billing", "units", "tariff", "energy", "power", "gas", "cylinder",
            "hospital", "clinic", "pathology", "diagnostic", "laboratory", "patient", "doctor", "report", "prescription",
            "vehicle", "motor", "chassis", "engine", "registration", "insurance", "policy", "premium", "nomination",
            "caste", "scheduled", "tribe", "backward", "domicile", "resident", "residential", "annual", "family", "ration", "welfare",
            "invoice", "salary", "payslip", "agreement", "affidavit", "notary", "challan", "vaccination", "discharge", "summary",
            "receipt", "safety", "allotment", "solvency", "broadband", "water", "property", "letter", "offer", "appointment",
            "relieving", "experience", "migration", "bonafide", "marriage", "bridegroom", "bride", "tenancy", "lease",
            "candidate", "applicant", "student", "employee", "member", "customer", "sir", "madam", "dear",
            "name", "surname", "given", "full", "beneficiary", "proprietor", "assessee", "taxpayer",
            "subscriber", "borrower", "depositor", "tenant", "lessee", "landlord", "lessor", "purchaser", "buyer", "seller", "vendor",
            "issuer", "signed", "signature", "thumb", "impression", "unknown", "verified", "original", "duplicate", "copy",
            "page", "total", "amount", "indian", "passport", "driving", "january", "february", "september",
            "october", "november", "december", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
            "shri", "smt", "kumari", "hindi", "english", "bengali", "marathi", "tamil", "telugu", "kannada", "gujarati", "punjabi", "urdu",
            "west", "bengal", "maharashtra", "bihar", "uttar", "pradesh", "assam", "odisha", "jharkhand", "gujarat", "rajasthan", "karnataka", "kerala", "tamil", "nadu", "punjab", "haryana"
        )
        return blacklists.any { Regex("\\b$it\\b").containsMatchIn(lower) } ||
            lower.contains("help@") || lower.contains("www.") || lower.contains(".gov") || lower.contains(".com") ||
            lower.contains("elector's") || lower.contains("father's") || lower.contains("mother's") || lower.contains("husband's")
    }

    internal fun isValidLatinName(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.length < 3 || trimmed.length > 42) return false
        if (trimmed.any { it.isDigit() }) return false
        val invalidChars = listOf('@', '#', '$', '%', '^', '&', '*', '(', ')', '_', '+', '=', '[', ']', '{', '}', ';', ':', '"', '<', '>', '/', '\\', '|')
        if (trimmed.any { it in invalidChars }) return false

        val asciiLetters = trimmed.count { it in 'a'..'z' || it in 'A'..'Z' }
        val nonSpaceChars = trimmed.count { !it.isWhitespace() }
        if (nonSpaceChars == 0 || asciiLetters < 3) return false

        if (asciiLetters.toDouble() / nonSpaceChars.toDouble() < 0.80) return false

        val hasVowel = trimmed.any { it.lowercaseChar() in "aeiouy" }
        return hasVowel
    }
}
