package com.mwaqas.aidb.shell.auth

/**
 * The same Supabase project the web portal uses. Only the PUBLIC project address and the public
 * "anon" key live here (both are already public in the website's config.js). The service-role key,
 * database password and signing key must never appear in the app.
 */
object Backend {
    /** The website (GitHub Pages); small public config files are read from here. */
    const val SITE = "https://mwaqas3341-aeo.github.io/A-I-DB/"
    const val URL = "https://bnvrblekeppkpvcjjpli.supabase.co"
    const val ANON_KEY = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImJudnJibGVrZXBwa3B2Y2pqcGxpIiwicm9sZSI6ImFub24iLCJpYXQiOjE3ODI3MTEyMjIsImV4cCI6MjA5ODI4NzIyMn0.9qmk8Msddi5FwQPY6SvM4WXVQiZUjLXJEsjxHdsgw68"
}
