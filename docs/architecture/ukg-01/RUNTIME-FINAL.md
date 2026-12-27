# UKG-01-AUTO-RUNTIME-FINAL — NETWORK FIX
Base: v2 / ffa3dbf291afba2f9b8c6a55e113e1b2c00365cb plus the verified prior uncommitted runtime-final package.

## Root cause and recovery
The existing container is running with the named graph_data volume and a dormant
HostConfig loopback mapping, but NetworkSettings.Ports contains an empty list.
Docker cannot publish a host port for an internal-only bridge. The previous
verified archive and reconcile journal must be kept. The archive was not
restored and is not proof of data equivalence.

The graph remains on its original internal bridge. Future graph Compose starts
have no direct published ports. The existing inactive exact loopback request
is tolerated only if actual graph bindings are empty and its only network is
the approved internal network. No graph recreation, stop, volume deletion or
restore is performed by this fix. The only new service is a separate
fixed-destination, bounded Java TCP relay using the existing digest-pinned
Neo4j image with a different entrypoint. It forwards opaque TLS to
knowledge-graph:7687; it has no access to credentials, certificates, graph
storage or Docker socket. Its dedicated non-internal bridge enables host
publication only at 127.0.0.1:17687. The relay itself has a route to external
networks; no claim of OS-level egress restriction is made. It is not a general
proxy and accepts no destination from clients. No other active network peers
are allowed. The image is reused; no new image download or dependency version.

## Execute
Source installer modifies only manifest files and runs offline tests. Run
from repository root, with the original graph running:
```powershell
python -B scripts/ukg/ukg01_runtime_final.py
python -B scripts/ukg/ukg01_runtime_final.py --apply
```
Do not use --reconcile-legacy: the old destructive branch is disabled.
JDK javac (PATH or JAVA_HOME), Maven, Docker Desktop, and existing private
material are required. On apply the public relay class is compiled with
--release 17 into a hash-addressed .local directory. No credentials in that
directory. The existing graph identity/volume and proxy identities are checked
before and after live Java TLS authentication. A newly created failing proxy
is stopped only if its identity is verified; unknown resources are untouched.
No PostgreSQL operation, no graph mutation query, no feature activation.
A previously created stopped proxy is preserved for diagnosis.
Acceptance requires actual IPv4 loopback mapping, pinned server TLS certificate,
fresh Java read-only test, identity stability, ACL, and offline regression.
Runtime GO does not close previously deferred UKG-01 workstreams.
Offline tests and Java source compilation only in author sandbox; no physical
Docker Desktop, Java driver live query, or Windows ACL tests executed there.
