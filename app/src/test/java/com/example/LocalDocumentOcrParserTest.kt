package com.example

import com.example.data.LocalDocumentOcrParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class LocalDocumentOcrParserTest {

    @Test
    fun incomeCertificateWithEmbeddedAadhaar_neverMisclassifiedAsAadhaar() {
        val ocr = """
            GOVERNMENT OF WEST BENGAL
            OFFICE OF THE BLOCK DEVELOPMENT OFFICER
            INCOME CERTIFICATE
            Certificate No: WB/2025/98421
            This is to certify that Sri Subhojit Paul, S/O Biplab Paul,
            bearing Aadhaar No: 4512 8890 1234, resident of Barasat, North 24 Parganas,
            has an annual family income of Rs. 96,000/- only.
            Block Development Officer
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Income Certificate", result.documentType)
        assertEquals("Subhojit Paul", result.personName)
    }

    @Test
    fun casteCertificateSentencePattern_extractsHolderNotFatherOrOfficer() {
        val ocr = """
            GOVERNMENT OF WEST BENGAL
            BACKWARD CLASSES WELFARE DEPARTMENT
            CASTE CERTIFICATE
            This is to certify that Kumari Ananya Das, daughter of Dipak Das
            of Village Krishnanagar, District Nadia belongs to Scheduled Caste.
            Sub-Divisional Officer
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Caste Certificate", result.documentType)
        assertEquals("Ananya Das", result.personName)
    }

    @Test
    fun domicileCertificateSentencePattern_extractsResidentName() {
        val ocr = """
            OFFICE OF THE DISTRICT MAGISTRATE
            DOMICILE CERTIFICATE
            Certified that Smt. Priya Mondal, wife of Arindam Mondal,
            is a permanent resident of Howrah, West Bengal for more than 15 years.
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Domicile Certificate", result.documentType)
        assertEquals("Priya Mondal", result.personName)
    }

    @Test
    fun birthCertificateWithParentAadhaarAndEpic_staysBirthCertificate() {
        val ocr = """
            GOVERNMENT OF WEST BENGAL
            FORM-5
            BIRTH CERTIFICATE
            (Issued under section 12 of the Registration of Births & Deaths Act)
            Name of Child: ARYAN SARKAR
            Sex: Male
            Date of Birth: 14/05/2021
            Name of Mother: RITA SARKAR   Aadhaar: 7621 3344 5511
            Name of Father: SUMAN SARKAR  EPIC: WBX1234567
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Birth Certificate", result.documentType)
        assertEquals("Aryan Sarkar", result.personName)
    }

    @Test
    fun admitCardWithExaminationKeyword_classifiedAsAdmitCardNotMarksheet() {
        val ocr = """
            WEST BENGAL BOARD OF SECONDARY EDUCATION
            ADMIT CARD
            MADHYAMIK PARIKSHA (SECONDARY EXAMINATION) 2025
            School Name: BARASAT GOVT HIGH SCHOOL
            Name of Candidate: RUPAM CHATTERJEE
            Son of: DEBASISH CHATTERJEE
            Roll No: 402112B   No: 0045
            Examination Centre: BARASAT PCS HIGH SCHOOL
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Admit Card", result.documentType)
        assertEquals("Rupam Chatterjee", result.personName)
    }

    @Test
    fun marksheet_skipsSchoolNameAndExtractsStudentName() {
        val ocr = """
            CENTRAL BOARD OF SECONDARY EDUCATION
            MARKS STATEMENT CUM CERTIFICATE
            School Name: DELHI PUBLIC SCHOOL KOLKATA
            Candidate's Name: SNEHA MUKHERJEE
            Mother's Name: SOMA MUKHERJEE
            Father's Name: ALOK MUKHERJEE
            Roll No: 12654321
            Total Marks Obtained: 468 / 500   CGPA: 9.6
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Marksheet", result.documentType)
        assertEquals("Sneha Mukherjee", result.personName)
    }

    @Test
    fun bankPassbook_skipsBankAndBranchNameAndExtractsAccountHolder() {
        val ocr = """
            STATE BANK OF INDIA
            SAVINGS BANK PASSBOOK
            Bank Name: STATE BANK OF INDIA
            Branch Name: DUM DUM CANTONMENT
            IFSC Code: SBIN0001824
            Account Number: 34219876541
            Account Holder Name: MR. PROSENJIT GHOSH
            CIF No: 88213456109
            Aadhaar Linked: 5421 9087 1234
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Bank Passbook", result.documentType)
        assertEquals("Prosenjit Ghosh", result.personName)
    }

    @Test
    fun electricityBill_extractsConsumerNameNotBoardName() {
        val ocr = """
            WEST BENGAL STATE ELECTRICITY DISTRIBUTION COMPANY LIMITED
            WBSEDCL ELECTRICITY BILL
            Consumer ID: 512094812
            Consumer Name: TAPAS KUMAR BANERJEE
            Meter No: WB998123
            Total Units Consumed: 245 kWh
            Amount Payable: Rs. 1840.00
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Electricity Bill", result.documentType)
        assertEquals("Tapas Kumar Banerjee", result.personName)
    }

    @Test
    fun vehicleRc_extractsOwnerNameNotVehicleMaker() {
        val ocr = """
            GOVERNMENT OF WEST BENGAL
            CERTIFICATE OF REGISTRATION
            FORM 23A
            Regn. Number: WB24AB4590
            Chassis No: ME4JC832KGT123456
            Engine No: JC83E1234567
            Owner Name: ROHIT VERMA
            S/O: MAHESH VERMA
            Fuel Used: PETROL
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Vehicle RC", result.documentType)
        assertEquals("Rohit Verma", result.personName)
    }

    @Test
    fun medicalReport_extractsPatientNameNotDoctorOrHospital() {
        val ocr = """
            APOLLO DIAGNOSTICS & PATHOLOGY LAB
            CLINICAL PATHOLOGY LAB REPORT
            Doctor Name: Dr. S. K. Sen
            Referred By: Dr. Amitabh Roy
            Patient Name: MRS. MOUSUMI HALDER
            Age / Sex: 42 Yrs / Female
            Hemoglobin: 12.8 g/dL
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Medical Report", result.documentType)
        assertEquals("Mousumi Halder", result.personName)
        assertNotEquals("Amitabh Roy", result.personName)
    }

    @Test
    fun aadhaarCardBilingual_extractsEnglishNameAboveDob() {
        val ocr = """
            भारत सरकार
            Government of India
            राहुल शर्मा
            Rahul Sharma
            DOB: 12/08/1996
            MALE
            4521 8934 7712
            Mera Aadhaar, Meri Pehchaan
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Aadhaar Card", result.documentType)
        assertEquals("Rahul Sharma", result.personName)
    }

    @Test
    fun panCardUnlabeledLegacy_extractsHolderNotFather() {
        val ocr = """
            INCOME TAX DEPARTMENT
            GOVT. OF INDIA
            Permanent Account Number Card
            ABCDE1234F
            RITWIK SEN
            SUBRATA SEN
            09/03/1998
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("PAN Card", result.documentType)
        assertEquals("Ritwik Sen", result.personName)
    }

    @Test
    fun voterIdTwoColumnLayout_extractsElectorNameNotFather() {
        val ocr = """
            ELECTION COMMISSION OF INDIA
            ELECTOR PHOTO IDENTITY CARD
            WBX4591203
            Elector's Name : SOURAV NASKAR
            Father's Name : BIMAL NASKAR
            Sex : Male
            Date of Birth : 21/11/1995
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Voter ID", result.documentType)
        assertEquals("Sourav Naskar", result.personName)
    }

    @Test
    fun passportMrz_combinesGivenNameAndSurnameCleanly() {
        val ocr = """
            REPUBLIC OF INDIA
            PASSPORT
            Type: P   Country Code: IND
            P<INDPAUL<<SUBHOJIT<<<<<<<<<<<<<<<<<<<<<<<<<
            Z458912345IND9608124M3205108<<<<<<<<<<<<<<04
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Passport", result.documentType)
        assertEquals("Subhojit Paul", result.personName)
    }

    @Test
    fun healthCardAyushman_extractsBeneficiaryName() {
        val ocr = """
            AYUSHMAN BHARAT PRADHAN MANTRI JAN AROGYA YOJANA
            PM-JAY HEALTH CARD
            Beneficiary Name: SOMA DEVI
            Year of Birth: 1984
            Gender: Female
            PMJAY ID: P98AB1234
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Health Card", result.documentType)
        assertEquals("Soma Devi", result.personName)
    }

    @Test
    fun labourCardEShram_extractsWorkerName() {
        val ocr = """
            MINISTRY OF LABOUR & EMPLOYMENT
            e-SHRAM CARD
            UAN: 1029 4857 1234
            Name: BIKRAM MAHATO
            Father's Name: HAREN MAHATO
            DOB: 04/02/1991
            Gender: Male
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Labour Card", result.documentType)
        assertEquals("Bikram Mahato", result.personName)
    }

    @Test
    fun landDeedKhatian_classifiedCorrectlyAndExtractsRaiyatName() {
        val ocr = """
            GOVERNMENT OF WEST BENGAL
            RECORD OF RIGHTS (PORCHA / KHATIAN)
            District: North 24 Parganas   Mouza: Habra
            Khatian No: 1452   Plot No: 882
            Name of Raiyat: NARAYAN CHANDRA DEY
            Father: LATE HARADHAN DEY
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Land Deed", result.documentType)
        assertEquals("Narayan Chandra Dey", result.personName)
    }

    @Test
    fun sanitizeDocumentType_neverLetsSecondaryAadhaarKeywordOverwriteValidType() {
        val result = LocalDocumentOcrParser.sanitizeDocumentType(
            detectedType = "Income Certificate",
            keywordText = "Income Certificate Aadhaar No 1234 5678 9012"
        )
        assertEquals("Income Certificate", result)
    }

    @Test
    fun marriageCertificate_extractsCategoryAndGroomName() {
        val ocr = """
            GOVERNMENT OF WEST BENGAL
            CERTIFICATE OF MARRIAGE
            (Under the Hindu Marriage Act, 1955)
            Name of Bridegroom: ARNAB CHAKRABORTY
            Name of Bride: PUJA SEN
            Date of Marriage: 18/02/2024
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Marriage Certificate", result.documentType)
        assertEquals("Arnab Chakraborty", result.personName)
    }

    @Test
    fun rentAgreement_extractsCategoryAndTenantName() {
        val ocr = """
            RESIDENTIAL RENT AGREEMENT
            THIS LEAVE AND LICENSE AGREEMENT is made on 01/04/2025
            Tenant Name: DEBASHIS SAHA
            Monthly Rent: Rs. 12,000/-
            Security Deposit: Rs. 24,000/-
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Rent Agreement", result.documentType)
        assertEquals("Debashis Saha", result.personName)
    }

    @Test
    fun salarySlip_extractsCategoryAndEmployeeName() {
        val ocr = """
            TATA CONSULTANCY SERVICES LTD
            SALARY SLIP - MARCH 2026
            Employee Name: SAYANTAN BOSE
            Emp ID: 1842901
            Basic Pay: 42,000
            Net Pay: 64,500
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Salary Slip", result.documentType)
        assertEquals("Sayantan Bose", result.personName)
    }

    @Test
    fun form16AndGstCertificate_classifiedAccurately() {
        val form16 = """
            FORM NO. 16
            Certificate under section 203 of the Income-tax Act, 1961
            Employee Name: ANIRBAN MITRA
            PAN of Employee: ABCDE1234F
        """.trimIndent()
        val f16 = LocalDocumentOcrParser.extractDetails(form16)
        assertEquals("Form 16", f16.documentType)
        assertEquals("Anirban Mitra", f16.personName)

        val gst = """
            GOVERNMENT OF INDIA
            FORM GST REG-06
            REGISTRATION CERTIFICATE
            GSTIN: 19ABCDE1234F1Z5
            Legal Name: SOUMEN TRADERS
        """.trimIndent()
        val gstRes = LocalDocumentOcrParser.extractDetails(gst)
        assertEquals("GST Certificate", gstRes.documentType)
        assertEquals("Soumen Traders", gstRes.personName)
    }

    @Test
    fun taxInvoiceAndVaccinationAndDischargeAndPuc_classifiedAccurately() {
        val invoice = """
            TAX INVOICE
            Invoice No: INV-2026-089
            Billed To: TANMOY KARMAKAR
            CGST 9%: Rs. 450   SGST 9%: Rs. 450
            Grand Total: Rs. 5,900
        """.trimIndent()
        val invRes = LocalDocumentOcrParser.extractDetails(invoice)
        assertEquals("Tax Invoice", invRes.documentType)
        assertEquals("Tanmoy Karmakar", invRes.personName)

        val vaccine = """
            MINISTRY OF HEALTH & FAMILY WELFARE
            PROVISIONAL CERTIFICATE FOR COVID-19 VACCINATION
            CoWIN
            Beneficiary Name: RINA BISWAS
            Age: 52   Gender: Female
        """.trimIndent()
        val vacRes = LocalDocumentOcrParser.extractDetails(vaccine)
        assertEquals("Vaccination Certificate", vacRes.documentType)
        assertEquals("Rina Biswas", vacRes.personName)

        val discharge = """
            AMRI HOSPITALS KOLKATA
            DISCHARGE SUMMARY
            Patient Name: MR. SUBHASISH ROY
            Admission Date: 02/03/2026
            Discharge Date: 06/03/2026
        """.trimIndent()
        val disRes = LocalDocumentOcrParser.extractDetails(discharge)
        assertEquals("Discharge Summary", disRes.documentType)
        assertEquals("Subhasish Roy", disRes.personName)

        val puc = """
            POLLUTION UNDER CONTROL CERTIFICATE
            PUC Certificate No: WB0294812
            Owner Name: KAUSHIK GANGULY
            Emission Test: PASS
        """.trimIndent()
        val pucRes = LocalDocumentOcrParser.extractDetails(puc)
        assertEquals("PUC Certificate", pucRes.documentType)
        assertEquals("Kaushik Ganguly", pucRes.personName)
    }

    @Test
    fun migrationCertificate_distinguishedFromTransferCertificate() {
        val ocr = """
            UNIVERSITY OF CALCUTTA
            MIGRATION CERTIFICATE
            Student Name: IPSITA BANERJEE
            Registration No: 224-1211-0451-21
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Migration Certificate", result.documentType)
        assertEquals("Ipsita Banerjee", result.personName)
    }

    @Test
    fun universalTitleAutoDetector_identifiesRareUnlistedDocuments() {
        val fireSafety = """
            WEST BENGAL FIRE & EMERGENCY SERVICES
            FIRE SAFETY CERTIFICATE
            Applicant Name: BISWAJIT KUNDU
            Premises: 42 MG Road
        """.trimIndent()
        val fireRes = LocalDocumentOcrParser.extractDetails(fireSafety)
        assertEquals("Fire Safety Certificate", fireRes.documentType)
        assertEquals("Biswajit Kundu", fireRes.personName)

        val allotment = """
            HOUSING DEVELOPMENT AUTHORITY
            ALLOTMENT LETTER
            Beneficiary Name: SANGITA PATRA
            Flat No: B-402
        """.trimIndent()
        val allotRes = LocalDocumentOcrParser.extractDetails(allotment)
        assertEquals("Allotment Letter", allotRes.documentType)
        assertEquals("Sangita Patra", allotRes.personName)
    }

    @Test
    fun compactIdCardCheck_distinguishesWalletCardsFromFullPageDocs() {
        org.junit.Assert.assertTrue(LocalDocumentOcrParser.isCompactIdCardType("Aadhaar Card"))
        org.junit.Assert.assertTrue(LocalDocumentOcrParser.isCompactIdCardType("PAN Card"))
        org.junit.Assert.assertTrue(LocalDocumentOcrParser.isCompactIdCardType("Voter ID"))
        org.junit.Assert.assertTrue(LocalDocumentOcrParser.isCompactIdCardType("Driving License"))
        org.junit.Assert.assertFalse(LocalDocumentOcrParser.isCompactIdCardType("Birth Certificate"))
        org.junit.Assert.assertFalse(LocalDocumentOcrParser.isCompactIdCardType("Salary Slip"))
        org.junit.Assert.assertFalse(LocalDocumentOcrParser.isCompactIdCardType("Rent Agreement"))
        org.junit.Assert.assertFalse(LocalDocumentOcrParser.isCompactIdCardType("Tax Invoice"))
        org.junit.Assert.assertFalse(LocalDocumentOcrParser.isCompactIdCardType("Fire Safety Certificate"))
    }

    @Test
    fun buildLocalFileNameBase_strictlyObeysNameBeforeTypeSettingAndSanitizes() {
        val nameFirst = LocalDocumentOcrParser.buildLocalFileNameBase(
            personName = "Rahul Das",
            documentType = "Birth Certificate",
            nameBeforeType = true,
            uniqueSuffix = "ab12"
        )
        assertEquals("Rahul_Das_Birth_Certificate_ab12", nameFirst)

        val typeFirst = LocalDocumentOcrParser.buildLocalFileNameBase(
            personName = "Rahul Das",
            documentType = "Birth Certificate",
            nameBeforeType = false,
            uniqueSuffix = "ab12"
        )
        assertEquals("Birth_Certificate_Rahul_Das_ab12", typeFirst)

        val sanitized = LocalDocumentOcrParser.buildLocalFileNameBase(
            personName = "A/B: Rahul * Das",
            documentType = "SC/ST Caste: Cert",
            nameBeforeType = true
        )
        assertEquals("A_B_Rahul_Das_SC_ST_Caste_Cert", sanitized)

        val unknownFallback = LocalDocumentOcrParser.buildLocalFileNameBase(
            personName = "Unknown",
            documentType = "Salary Slip",
            nameBeforeType = false
        )
        org.junit.Assert.assertTrue(unknownFallback.startsWith("Salary_Slip_Client_"))
        org.junit.Assert.assertFalse(unknownFallback.contains("Unknown"))
    }

    @Test
    fun genericPhoneAndWhatsAppFileNames_detectedForSmartOcrNaming() {
        org.junit.Assert.assertTrue(LocalDocumentOcrParser.isGenericCameraOrMessagingFileName("IMG_20261211_142209.jpg"))
        org.junit.Assert.assertTrue(LocalDocumentOcrParser.isGenericCameraOrMessagingFileName("WhatsApp Image 2026-12-11 at 10.22.15 AM.jpeg"))
        org.junit.Assert.assertTrue(LocalDocumentOcrParser.isGenericCameraOrMessagingFileName("Screenshot_20261211-102215.png"))
        org.junit.Assert.assertFalse(LocalDocumentOcrParser.isGenericCameraOrMessagingFileName("Rahul_Das_Birth_Certificate.pdf"))
    }

    @Test
    fun gramSabhaAndPrabhatWords_neverTriggerAbhaHealthCardFalsePositive() {
        val ocr = """
            OFFICE OF THE GRAM SABHA PANCHAYAT
            SOLVENCY CERTIFICATE
            Applicant Name: PRABHAT KUMAR MAITI
            Village: Rampur
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Solvency Certificate", result.documentType)
        assertEquals("Prabhat Kumar Maiti", result.personName)
    }

    @Test
    fun studentIdentityCard_neverMisclassifiedAsVoterId() {
        val ocr = """
            ST. XAVIER'S COLLEGE KOLKATA
            STUDENT IDENTITY CARD
            Student ID: SXC2026041
            Student Name: RIYA SENGUPTA
            Department: Computer Science
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("ID Card", result.documentType)
        assertEquals("Riya Sengupta", result.personName)
    }

    @Test
    fun nonVehicleCertificateOfRegistration_neverMisclassifiedAsVehicleRc() {
        val ocr = """
            REGISTRAR OF SOCIETIES
            CERTIFICATE OF REGISTRATION
            Society Name: BENGAL CULTURAL FORUM
            Applicant Name: DEBAJYOTI SEN
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertNotEquals("Vehicle RC", result.documentType)
        assertEquals("Debajyoti Sen", result.personName)
    }

    @Test
    fun offerLetterWithDearCandidate_skipsSalutationAndExtractsRealEmployeeName() {
        val ocr = """
            INFOSYS LIMITED
            OFFER LETTER
            Dear Candidate,
            We are pleased to offer employment to you.
            Employee Name: KALYAN BHATTACHARYA
            Joining Date: 01/07/2026
        """.trimIndent()

        val result = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Offer Letter", result.documentType)
        assertEquals("Kalyan Bhattacharya", result.personName)
    }

    @Test
    fun sanitizeDocumentType_mapsItrAliasToItrAcknowledgementNotPanCard() {
        assertEquals("ITR Acknowledgement", LocalDocumentOcrParser.sanitizeDocumentType("Income Tax Return"))
        assertEquals("ITR Acknowledgement", LocalDocumentOcrParser.sanitizeDocumentType("ITR"))
        assertEquals("Form 16", LocalDocumentOcrParser.sanitizeDocumentType("Form 16"))
    }

    @Test
    fun realForm16AndItrVWithIncomeTaxHeader_neverMisclassifiedAsPanCard() {
        val form16 = """
            INCOME TAX DEPARTMENT
            FORM NO. 16
            Certificate under section 203 of the Income-tax Act, 1961
            Permanent Account Number of Employee: ABCDE1234F
            Name of Employee: ANIRBAN MITRA
        """.trimIndent()
        val f16 = LocalDocumentOcrParser.extractDetails(form16)
        assertEquals("Form 16", f16.documentType)
        assertEquals("Anirban Mitra", f16.personName)

        val itrV = """
            INCOME TAX DEPARTMENT
            INDIAN INCOME TAX RETURN VERIFICATION FORM (ITR-V)
            Assessment Year: 2025-26
            Permanent Account Number: ABCDE1234F
            Name: SUMAN PAN
        """.trimIndent()
        val itrRes = LocalDocumentOcrParser.extractDetails(itrV)
        assertEquals("ITR Acknowledgement", itrRes.documentType)
        assertEquals("Suman Pan", itrRes.personName)
    }

    @Test
    fun bankStatementWithIfscAndBankBrand_neverMisclassifiedAsPassbook() {
        val ocr = """
            STATE BANK OF INDIA
            STATEMENT OF ACCOUNT
            Branch Name: SALT LAKE SECTOR V
            IFSC: SBIN0004201   Account No: 30981234567
            Account Holder Name: DEEPAK KUMAR SHAW
        """.trimIndent()

        val res = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Bank Statement", res.documentType)
        assertEquals("Deepak Kumar Shaw", res.personName)
    }

    @Test
    fun bilingualPanCard_neverExtractsWordNameInsteadOfHolder() {
        val ocr = """
            INCOME TAX DEPARTMENT
            GOVT. OF INDIA
            Permanent Account Number Card
            ABCDE1234F
            नाम / Name
            RITWIK SEN
            पिता का नाम / Father's Name
            SUBRATA SEN
            09/03/1998
        """.trimIndent()

        val res = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("PAN Card", res.documentType)
        assertEquals("Ritwik Sen", res.personName)
    }

    @Test
    fun vehicleRcWithMakerNameBeforeOwnerName_extractsRealOwner() {
        val ocr = """
            CERTIFICATE OF REGISTRATION
            FORM 23A
            Chassis No: ME4JC832KGT123456
            Engine No: JC83E1234567
            Maker's Name: HONDA MOTORCYCLE AND SCOOTER
            Model Name: ACTIVA SIXG
            Owner Name: ROHIT VERMA
        """.trimIndent()

        val res = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Vehicle RC", res.documentType)
        assertEquals("Rohit Verma", res.personName)
    }

    @Test
    fun twoColumnRowClusteredNameAndFatherOnSameLine_extractsHolderCleanly() {
        val ocr = """
            WEST BENGAL COUNCIL OF HIGHER SECONDARY EDUCATION
            MARKSHEET
            Candidate's Name: SOURAV NASKAR   Father's Name: BIMAL NASKAR
            Roll No: 401290   CGPA: 9.1
        """.trimIndent()

        val res = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Marksheet", res.documentType)
        assertEquals("Sourav Naskar", res.personName)
    }

    @Test
    fun passportMrzMultiWordSurname_parsedCleanly() {
        val ocr = """
            REPUBLIC OF INDIA
            PASSPORT
            P<INDROY<CHOUDHURY<<ARJUN<<<<<<<<<<<<<<<<<<<<<
            Z991234567IND9401015M3101019<<<<<<<<<<<<<<02
        """.trimIndent()

        val res = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Passport", res.documentType)
        assertEquals("Arjun Roy Choudhury", res.personName)
    }

    @Test
    fun eAadhaarWithDownloadDateAboveAddress_ignoresDownloadDateAndExtractsPerson() {
        val ocr = """
            Unique Identification Authority of India
            Government of India
            Enrolment No: 1234/56789/00112
            To
            Rahul Sharma
            S/O Biplab Sharma
            Vivekananda Park
            Download Date: 12/03/2025
            4521 8934 7712
        """.trimIndent()

        val res = LocalDocumentOcrParser.extractDetails(ocr)
        assertEquals("Aadhaar Card", res.documentType)
        assertEquals("Rahul Sharma", res.personName)
    }
}
