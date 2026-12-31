# Upgrade to the simplified release (0.7.1)

1. Stop the old application. Back up the entire old data directory (embedded H2), or the configured PostgreSQL database.
2. Extract the new ZIP to a fresh directory. Open the directory containing pom.xml in IntelliJ. If using H2 and you want to retain your saved contracts, copy the backed-up data directory to that project root. For PostgreSQL, retain the approved datasource settings. Do not run two builders against one database simultaneously.
3. Reapply your existing Ollama, GitHub and optional MongoDB settings. Remove BUILDER_SECURITY_ENABLED and the BUILDER_ADMIN_*, BUILDER_DEVELOPER_*, BUILDER_REVIEWER_* environment variables from your IntelliJ run configuration; they are no longer used. No login is needed.
4. Run mvn clean test and mvn spring-boot:run with Java 21. Go to http://localhost:8090. Browse a local project or select GitHub repository/branch. Review saved contracts in the dashboard.
5. Existing SQL project IDs, revisions, snapshots and AI cache remain compatible. The new schema no longer creates PR or governance tables. If you previously ran those versions, their unused tables remain untouched; no DROP TABLE is performed and no existing data is automatically deleted.
6. If you manually copied a previous target repository contract-gate workflow into GitHub, remove that old workflow and any associated required check using your repository's normal administration process. This ZIP does not change any remote repository.
7. If a migration fails, stop the app and restore the backup. Merge any separate local code modifications manually; this ZIP is a complete clean release based on Milestone 6 with the useful runtime comparison from Milestone 7.

The full Maven build and external service integrations require local verification. No database data, credentials or downloaded AI models are bundled. Keep this unauthenticated application on loopback.
