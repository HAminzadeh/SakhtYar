package com.sakhtyar.knowledge.ukg;

import java.time.Instant;
import java.util.*;
import static com.sakhtyar.knowledge.ukg.GraphCore.*;
import com.sakhtyar.knowledge.ukg.GraphCore.Error;

/** Storage contract and reference implementation. Not registered as a runtime bean. */
public final class GraphSnapshots {
    private GraphSnapshots() {}
    public record Snapshot(Version version, List<Node> nodes, List<Edge> edges, Receipt receipt) {
        public Snapshot { nodes=List.copyOf(nodes); edges=List.copyOf(edges); Objects.requireNonNull(version); Objects.requireNonNull(receipt); }
        public static Snapshot checked(Version v,List<Node> n,List<Edge> e,Instant now) {
            var nn=List.copyOf(n); var ee=List.copyOf(e); return new Snapshot(v,nn,ee,validate(v,nn,ee,now));
        }
    }
    public interface Repository {
        void stage(Snapshot snapshot, Instant now);
        Optional<Snapshot> current(Namespace namespace);
        void promote(Namespace namespace, UUID target, UUID expectedCurrent, Approval approval, Instant now);
        void rollback(Namespace namespace, UUID target, UUID expectedCurrent, Approval approval, Instant now);
    }
    /** Reference semantics for adapter contract tests only; not durable storage or authorization. */
    public static final class ReferenceRepository implements Repository {
        private record Key(Namespace namespace, UUID id) {}
        private final Map<Key,Snapshot> staged=new HashMap<>();
        private final Map<Namespace,UUID> pointers=new HashMap<>();
        private final Set<Key> published=new HashSet<>();
        public synchronized void stage(Snapshot s,Instant now) {
            require(validate(s.version(),s.nodes(),s.edges(),now).equals(s.receipt()),Error.INVALID);
            var key=new Key(s.version().namespace(),s.version().id());
            var old=staged.get(key); require(old==null||old.receipt().equals(s.receipt()),Error.DUPLICATE);
            staged.putIfAbsent(key,s);
        }
        public synchronized Optional<Snapshot> current(Namespace ns){return Optional.ofNullable(staged.get(new Key(ns,pointers.get(ns))));}
        public synchronized void promote(Namespace ns,UUID target,UUID expected,Approval approval,Instant now){switchTo(ns,target,expected,approval,now,false);}
        public synchronized void rollback(Namespace ns,UUID target,UUID expected,Approval approval,Instant now){switchTo(ns,target,expected,approval,now,true);}
        private void switchTo(Namespace ns,UUID target,UUID expected,Approval approval,Instant now,boolean rollback){
            var key=new Key(ns,target); var s=staged.get(key); require(s!=null,Error.INVALID);
            require(!rollback||published.contains(key),Error.DENIED);
            require(validate(s.version(),s.nodes(),s.edges(),now).equals(s.receipt()),Error.STALE);
            require(approval!=null&&approval.contentHash().equals(s.receipt().contentHash()),Error.STALE);
            var current=pointers.get(ns); if(target.equals(current))return;
            require(Objects.equals(current,expected),Error.STALE); published.add(key); pointers.put(ns,target);
        }
    }
}
