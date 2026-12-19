package com.mwaqas.aidb.shell.data

import com.mwaqas.aidb.shell.auth.AuthApi
import com.mwaqas.aidb.shell.auth.HttpBytes
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class FundYear(val id: String, val label: String, val start: String, val end: String)
data class FundSchool(val emis: String, val name: String, val tehsil: String, val district: String)
data class FundAccount(val id: String, val opening: Double)
data class FundMonthRow(val month: Int, val opening: Double, val income: Double, val expenses: Double, val closing: Double)
data class FundTxn(val id: String, val date: String, val type: String, val incomeCategory: String, val description: String, val ref: String, val amount: Double)
class FundReceipts(val quarters: Map<Int, Double>, val other: Double, val profit: Double)
data class FundArchive(val id: String, val yearId: String, val status: String, val schools: String, val generatedAt: String, val driveUrl: String, val error: String)

data class FundImportDetail(val row: Int, val emis: String, val status: String, val reason: String)
class FundImportChunk(val imported: Int, val skipped: Int, val failed: Int, val details: List<FundImportDetail>, val error: String)
class FundImportSummary(val total: Int, val imported: Int, val skipped: Int, val failed: Int, val notable: List<FundImportDetail>)

/** FUND Record Management (NSB / FTF): same tables, functions and edge functions as the web portal's js/fund.js. */
object FundApi {

    val MONTH_NAMES = mapOf(7 to "July", 8 to "August", 9 to "September", 10 to "October", 11 to "November", 12 to "December", 1 to "January", 2 to "February", 3 to "March", 4 to "April", 5 to "May", 6 to "June")
    val FISCAL_MONTHS = listOf(7, 8, 9, 10, 11, 12, 1, 2, 3, 4, 5, 6)

    /** "July 2026" — never a bare month name, since July appears in both halves of a financial year. */
    fun monthLabel(month: Int, financialYear: String): String {
        val name = MONTH_NAMES[month] ?: return ""
        if (financialYear.isEmpty()) return name
        val y1 = financialYear.split("-")[0].toIntOrNull() ?: return name
        return name + " " + (if (month >= 7) y1 else y1 + 1)
    }

    /** "Rs 25,000" like the web's fundMoney(). */
    fun money(n: Double): String = "Rs " + String.format(Locale.US, "%,.0f", n)

    private fun JSONObject.str(name: String): String = if (!has(name) || isNull(name)) "" else optString(name).trim()

    private suspend fun rows(path: String, token: String): JSONArray {
        val r = AuthApi.get(path, token)
        if (r.code !in 200..299) throw Exception(errorOf(r.body, "HTTP ${r.code}"))
        return JSONArray(r.body)
    }

    private fun errorOf(body: String, fallback: String): String = try { JSONObject(body).optString("message", "").ifBlank { fallback } } catch (e: Exception) { fallback }

    private fun check(code: Int, body: String) {
        if (code !in 200..299) throw Exception(errorOf(body, "Request failed ($code)"))
    }

    private fun enc(s: String): String = DashboardApi.enc(s)

    suspend fun ensureYears(token: String) {
        AuthApi.rpc("fund_ensure_financial_years", "{}", token)
    }

    suspend fun years(token: String): List<FundYear> {
        val a = rows("fund_financial_years?select=id,financial_year,start_date,end_date&order=financial_year.desc", token)
        val out = ArrayList<FundYear>()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            out.add(FundYear(o.str("id"), o.str("financial_year"), o.str("start_date"), o.str("end_date")))
        }
        return out
    }

    suspend fun schools(search: String, token: String): List<FundSchool> {
        val body = JSONObject().put("p_search", if (search.isEmpty()) JSONObject.NULL else search).toString()
        val r = AuthApi.rpc("fund_visible_schools", body, token)
        if (r.code !in 200..299) return emptyList()
        val a = JSONArray(r.body)
        val out = ArrayList<FundSchool>()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            out.add(FundSchool(o.str("emis"), o.str("school_name"), o.str("tehsil"), o.str("district")))
        }
        return out
    }

    /** Bank / account details box (label to value, value empty when not on file). */
    suspend fun accountInfo(nsb: Boolean, emis: String, token: String): List<Pair<String, String>> {
        val cols = if (nsb) "bank_name,bank_address,branch_code,iban_no" else "has_ftf_account,ftf_bank_name,ftf_bank_branch,ftf_iban_account_no"
        val a = rows("public_schools?select=$cols&emis=eq.${enc(emis)}&limit=1", token)
        if (a.length() == 0) return emptyList()
        val o = a.getJSONObject(0)
        fun v(k: String): String {
            if (!o.has(k) || o.isNull(k)) return ""
            val x = o.opt(k)
            if (x is Boolean) return if (x) "true" else ""
            return o.optString(k).trim()
        }
        return if (nsb) listOf("Bank Name" to v("bank_name"), "Branch Code" to v("branch_code"), "Bank Address" to v("bank_address"), "NSB Account / IBAN Number" to v("iban_no"))
        else listOf("Has FTF Account" to v("has_ftf_account"), "Bank Name" to v("ftf_bank_name"), "Bank Branch" to v("ftf_bank_branch"), "FTF Account / IBAN Number" to v("ftf_iban_account_no"))
    }

    suspend fun account(emis: String, fundType: String, fyId: String, token: String): FundAccount? {
        val a = rows("fund_accounts?select=id,opening_balance&emis_code=eq.${enc(emis)}&fund_type=eq.$fundType&financial_year_id=eq.${enc(fyId)}&limit=1", token)
        if (a.length() == 0) return null
        val o = a.getJSONObject(0)
        return FundAccount(o.str("id"), o.optDouble("opening_balance", 0.0))
    }

    suspend fun carryForward(emis: String, fundType: String, fyId: String, token: String): Double {
        val body = JSONObject().put("p_emis", emis).put("p_fund_type", fundType).put("p_financial_year_id", fyId).toString()
        val r = AuthApi.rpc("fund_previous_year_closing_balance", body, token)
        if (r.code !in 200..299) throw Exception(errorOf(r.body, "Could not read the previous year's balance."))
        return r.body.trim().trim('"').toDoubleOrNull() ?: 0.0
    }

    suspend fun createAccount(emis: String, fundType: String, fyId: String, opening: Double, userId: String, token: String) {
        val b = JSONObject().put("emis_code", emis).put("fund_type", fundType).put("financial_year_id", fyId).put("opening_balance", opening).put("created_by", userId)
        val r = AuthApi.post("fund_accounts", b.toString(), token)
        check(r.code, r.body)
    }

    suspend fun updateOpening(accountId: String, amount: Double, token: String) {
        val r = AuthApi.patch("fund_accounts?id=eq.${enc(accountId)}", JSONObject().put("opening_balance", amount).toString(), token)
        check(r.code, r.body)
    }

    suspend fun monthlySummary(accountId: String, token: String): List<FundMonthRow> {
        val a = rows("fund_monthly_summary?select=month,opening_balance,total_income,total_expenses,closing_balance&fund_account_id=eq.${enc(accountId)}", token)
        val out = ArrayList<FundMonthRow>()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            out.add(FundMonthRow(o.optInt("month"), o.optDouble("opening_balance", 0.0), o.optDouble("total_income", 0.0), o.optDouble("total_expenses", 0.0), o.optDouble("closing_balance", 0.0)))
        }
        return out
    }

    suspend fun receipts(emis: String, fyId: String, token: String): FundReceipts {
        val a = rows("nsb_receipts?select=income_type,quarter,amount&emis_code=eq.${enc(emis)}&financial_year_id=eq.${enc(fyId)}", token)
        val q = HashMap<Int, Double>()
        var other = 0.0
        var profit = 0.0
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            when (o.str("income_type")) {
                "quarterly" -> q[o.optInt("quarter")] = o.optDouble("amount", 0.0)
                "other" -> other = o.optDouble("amount", 0.0)
                "profit" -> profit = o.optDouble("amount", 0.0)
            }
        }
        return FundReceipts(q, other, profit)
    }

    suspend fun transactions(accountId: String, token: String): List<FundTxn> {
        val a = rows("fund_transactions?select=id,transaction_date,transaction_type,income_category,description,reference_no,amount&fund_account_id=eq.${enc(accountId)}&order=transaction_date.desc&limit=100", token)
        val out = ArrayList<FundTxn>()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            out.add(FundTxn(o.str("id"), o.str("transaction_date"), o.str("transaction_type"), o.str("income_category"), o.str("description"), o.str("reference_no"), o.optDouble("amount", 0.0)))
        }
        return out
    }

    suspend fun deleteTransaction(id: String, token: String) {
        val r = AuthApi.delete("fund_transactions?id=eq.${enc(id)}", token)
        check(r.code, r.body)
    }

    /** First day of a fiscal month inside the financial year (where the one-total-per-month row is stored). */
    fun monthToDate(financialYear: String, month: Int): String {
        val y1 = financialYear.split("-")[0].toInt()
        return (if (month >= 7) y1 else y1 + 1).toString() + "-" + String.format(Locale.US, "%02d", month) + "-01"
    }

    /** One total per month for expenses (both funds) or FTF income: select, then delete / update / insert, like the web. */
    suspend fun setMonthlyTotal(
        isIncome: Boolean, fundType: String, accountId: String, emis: String, fyId: String, financialYear: String,
        month: Int, amount: Double, userId: String, token: String,
    ): String {
        val type = if (isIncome) "income" else "expense"
        val ex = rows("fund_transactions?select=id&fund_account_id=eq.${enc(accountId)}&month=eq.$month&transaction_type=eq.$type", token)
        if (ex.length() > 1) {
            if (isIncome) return "This month already has multiple itemized income entries — edit or delete them individually in Recent Transactions below."
            throw Exception("JSON object requested, multiple (or no) rows returned")
        }
        val existingId = if (ex.length() == 1) ex.getJSONObject(0).str("id") else ""
        if (amount == 0.0 && existingId.isNotEmpty()) {
            check(AuthApi.delete("fund_transactions?id=eq.${enc(existingId)}", token).let { it.code }, "")
        } else if (existingId.isNotEmpty()) {
            val r = AuthApi.patch("fund_transactions?id=eq.${enc(existingId)}", JSONObject().put("amount", amount).toString(), token)
            check(r.code, r.body)
        } else if (amount > 0.0) {
            val b = JSONObject().put("fund_account_id", accountId).put("emis_code", emis).put("fund_type", fundType).put("financial_year_id", fyId)
                .put("transaction_type", type).put(if (isIncome) "income_category" else "expense_category", if (isIncome) "Total Monthly Income" else "Total Monthly Expense")
                .put("month", month).put("transaction_date", monthToDate(financialYear, month)).put("amount", amount).put("created_by", userId)
            val r = AuthApi.post("fund_transactions", b.toString(), token)
            check(r.code, r.body)
        }
        return ""
    }

    /** NSB quarterly / other / profit receipt: select, then update or insert. */
    suspend fun setReceipt(
        accountId: String, emis: String, fyId: String, incomeType: String, quarter: Int?, amount: Double, userId: String, token: String,
    ) {
        var path = "nsb_receipts?select=id&emis_code=eq.${enc(emis)}&financial_year_id=eq.${enc(fyId)}&income_type=eq.$incomeType"
        path += if (incomeType == "quarterly" && quarter != null) "&quarter=eq.$quarter" else "&quarter=is.null"
        val ex = rows(path, token)
        if (ex.length() > 0) {
            val r = AuthApi.patch("nsb_receipts?id=eq.${enc(ex.getJSONObject(0).str("id"))}", JSONObject().put("amount", amount).toString(), token)
            check(r.code, r.body)
        } else {
            val b = JSONObject().put("fund_account_id", accountId).put("emis_code", emis).put("financial_year_id", fyId).put("income_type", incomeType)
                .put("quarter", if (incomeType == "quarterly" && quarter != null) quarter else JSONObject.NULL).put("amount", amount).put("created_by", userId)
            val r = AuthApi.post("nsb_receipts", b.toString(), token)
            check(r.code, r.body)
        }
    }

    // ---- workbooks, sync and archives (edge functions, same as the web) ----

    suspend fun syncWorkbook(fundType: String, token: String) {
        val fn = if (fundType == "NSB") "fund-sync-user-nsb-workbook" else "fund-sync-user-ftf-workbook"
        AuthApi.postFunction(fn, "{}", token)
    }

    /** Rebuilds the Google Drive annual archive; returns an error text, or "" when fine. */
    suspend fun generateArchive(fundType: String, fyId: String, token: String): String {
        val r = AuthApi.postFunction("fund-generate-annual-archive", JSONObject().put("financial_year_id", fyId).put("fund_type", fundType).toString(), token)
        return try {
            val o = JSONObject(r.body)
            val res = o.optJSONArray("results")?.optJSONObject(0)
            if (!o.optBoolean("success", false) || (res != null && res.optString("status") == "failed")) {
                (res?.optString("message", "") ?: "").ifBlank { o.optString("message", "unknown error") }
            } else ""
        } catch (e: Exception) { "" }
    }

    suspend fun downloadWorkbook(fundType: String, financialYear: String, token: String): HttpBytes {
        val fn = if (fundType == "NSB") "fund-download-user-workbook" else "fund-download-user-ftf-workbook"
        val q = if (financialYear.isNotEmpty()) "?financial_year=" + enc(financialYear) else ""
        return AuthApi.getFunctionBytes(fn + q, token)
    }

    suspend fun archives(fundType: String, token: String): Pair<List<FundYear>, Map<String, FundArchive>> {
        val ys = rows("fund_financial_years?select=id,financial_year,start_date,end_date&order=financial_year.desc", token)
        val years = ArrayList<FundYear>()
        for (i in 0 until ys.length()) {
            val o = ys.getJSONObject(i)
            years.add(FundYear(o.str("id"), o.str("financial_year"), o.str("start_date"), o.str("end_date")))
        }
        val ar = rows("fund_annual_archives?select=*&fund_type=eq.$fundType", token)
        val by = HashMap<String, FundArchive>()
        for (i in 0 until ar.length()) {
            val o = ar.getJSONObject(i)
            by[o.str("financial_year_id")] = FundArchive(o.str("id"), o.str("financial_year_id"), o.str("status"), o.str("school_count"), o.str("generated_at"), o.str("google_drive_url"), o.str("error_message"))
        }
        return Pair(years, by)
    }

    suspend fun downloadArchive(archiveId: String, token: String): HttpBytes =
        AuthApi.getFunctionBytes("fund-download-archive?archive_id=" + enc(archiveId), token)

    // ---- bulk Excel import (admin only; the database function enforces the rules) ----

    /** Sends one chunk of rows to fund_bulk_import_nsb / fund_bulk_import_ftf, like the web. */
    suspend fun bulkImport(fundType: String, rows: List<Map<String, String>>, token: String): FundImportChunk {
        val arr = JSONArray()
        for (r in rows) {
            val o = JSONObject()
            for ((k, v) in r) o.put(k, v)
            arr.put(o)
        }
        val body = JSONObject().put("p_rows", arr).toString()
        val r = AuthApi.rpc(if (fundType == "NSB") "fund_bulk_import_nsb" else "fund_bulk_import_ftf", body, token)
        if (r.code !in 200..299) return FundImportChunk(0, 0, rows.size, emptyList(), errorOf(r.body, "HTTP " + r.code))
        return try {
            val o = JSONObject(r.body)
            val da = o.optJSONArray("details") ?: JSONArray()
            val details = ArrayList<FundImportDetail>()
            for (i in 0 until da.length()) {
                val d = da.getJSONObject(i)
                details.add(FundImportDetail(d.optInt("row"), d.str("emis"), d.str("status"), d.str("reason")))
            }
            FundImportChunk(o.optInt("imported"), o.optInt("skipped"), o.optInt("failed"), details, "")
        } catch (e: Exception) {
            FundImportChunk(0, 0, rows.size, emptyList(), "Unexpected reply from the server.")
        }
    }

    /** Ids of the financial years with these labels (used to refresh their annual archives after an import). */
    suspend fun yearIds(labels: List<String>, token: String): List<String> {
        if (labels.isEmpty()) return emptyList()
        val inList = labels.joinToString(",") { enc(it) }
        val a = rows("fund_financial_years?select=id,financial_year&financial_year=in.($inList)", token)
        val out = ArrayList<String>()
        for (i in 0 until a.length()) out.add(a.getJSONObject(i).str("id"))
        return out
    }
}
