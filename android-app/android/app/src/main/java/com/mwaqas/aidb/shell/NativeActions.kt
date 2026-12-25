package com.mwaqas.aidb.shell

/**
 * The actions this app version codes natively. Everything else in app-update/actions.json is shown by the app as
 * "Open on web" (kind web) or run from its description (kind form), so a new web option never needs a new build to appear.
 * When you build an action natively, add its id here AND set "kind": "native" in actions.json
 * (node tools/validate-actions.mjs checks that the two agree).
 */
object NativeActions {
    val IDS: Set<String> = setOf(
        // BEGIN-IDS
        "hr.transfer",
        "hr.mutual_transfer",
        "hr.transfer_in",
        "hr.delete_row",
        "hr.undo_revert",
        "hr.renew_contract",
        "hr.td_from_staff",
        "hr.awaiting_excel_print",
        "hr.import_template",
        "hr.add_staff",
        "hr.edit_record",
        "hr.promotion",
        "hr.retirement",
        "hr.resignation",
        "hr.termination",
        "hr.death",
        "hr.end_contract",
        "hr.assign_awaiting",
        "hr.complete_td",
        "hr.cancel_td",
        "hr.revert_awaiting",
        "hr.download_staff_statement",
        "hr.download_head_teachers",
        "hr.download_sne",
        "school-data.export_excel",
        "visit-planner.export_excel",
        "inspection.my_bill",
        "inspection.performance_certificate",
        "inspection.prepare_budget",
        "inspection.aeo_bills",
        "fund.edit_opening",
        "fund.edit_monthly",
        "fund.delete_txn",
        "fund.bulk_import",
        "fund.download_templates",
        "fund.downloads",
        "profile.edit_profile",
        "private-reg-report.download_word",
        "private-reg-report.print",
        // END-IDS
    )
}
