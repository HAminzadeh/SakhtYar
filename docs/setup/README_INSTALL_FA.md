# SakhtYar Claude engineering tools (REF-01)

Run `Run-Claude-Free.cmd` from the repository root in IntelliJ Terminal. The existing runtime profile and private `_claude_launcher` settings are not relocated. CodeGraph and the context MCP remain independent. The original overlay guide is retained verbatim at [historical installation guide](../../archive/legacy-documents/claude-install/README_INSTALL_FA.md); do not apply that old overlay to the current checkout.

The standalone Java 17+ engineering projects retain their existing Maven groupId/artifactId/version. For source verification in an approved development environment (no automatic dependency installation by REF-01):

```powershell
mvn -f engineering/context-engine/pom.xml test
mvn -f engineering/context-engine/pom.xml install
mvn -f engineering/launcher-ui/pom.xml compile
```

After the builds, use the root launcher and verify both MCP entries in an authorized local Claude session. The existing launcher handles runtime dependency copying. Do not publish private profiles, tokens, transcripts, or context.db. The historical guide retains operational limitations and proxy instructions. This guide does not assert runtime acceptance.
