# UKG-02 snapshot increment
Reference repository contract only, not a durable Neo4j adapter. No Spring registration, API, database or production effects. Namespace isolation in the reference implementation is not authorization. Approval is a content-hash check, not an authenticated reviewer decision. Empty snapshots are allowed for contract tests. Source freshness is checked against the snapshot revision, not a live source.

Java 21 standalone smoke: 13 checks passed, including concurrent compare-and-set promotion, repeated stage/promotion, rollback to previously published snapshot, namespace separation and invalid receipt rejection. Maven, Windows installer and Neo4j not run. UKG-02 remains PARTIAL_NO_GO.

Commit draft: feat(ukg-02): define snapshot repository and reference promotion semantics
