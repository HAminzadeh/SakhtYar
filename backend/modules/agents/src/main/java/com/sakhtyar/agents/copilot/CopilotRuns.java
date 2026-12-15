package com.sakhtyar.agents.copilot;

import static com.sakhtyar.agents.copilot.CopilotContract.*;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;

/** Bounded in-memory replay. No question text or raw provider output is retained. */
public final class CopilotRuns {
    public record Owner(String actor, Set<String> permissions, Scope scope, UUID caseId) {
        public Owner { Objects.requireNonNull(actor); permissions=Set.copyOf(permissions); Objects.requireNonNull(scope); }
        @Override public String toString(){return "CopilotOwner[redacted]";}
    }
    private static final int CAPACITY=128, PER_ACTOR=8;
    private static final Duration TTL=Duration.ofMinutes(5);
    private final Clock clock;
    private final Map<UUID,Run> runs=new HashMap<>();
    private record Identity(UUID conversation, UUID request, Topic topic, String digest) {}
    private static final class Run {
        final Owner owner; final Identity identity; final Ticket ticket; final Instant expires;
        final List<Event> events=new ArrayList<>(); boolean running,terminal;
        Run(Owner owner,Identity identity,Ticket ticket,Instant expires){this.owner=owner;this.identity=identity;this.ticket=ticket;this.expires=expires;events.add(new Event(1,"status","درخواست پذیرفته شد",null));}
    }
    public CopilotRuns(Clock clock){this.clock=Objects.requireNonNull(clock);}
    public synchronized Ticket create(Owner owner,Request request,String digest){
        purge(); if(owner.scope()!=request.scope()||!Objects.equals(owner.caseId(),request.caseId()))throw denied();
        Identity identity=new Identity(request.conversationId(),request.requestId(),request.topic(),digest);
        for(Run r:runs.values())if(r.owner.equals(owner)&&r.identity.request.equals(request.requestId())){
            if(!r.identity.equals(identity))throw new IllegalArgumentException("COPILOT_REQUEST_CONFLICT"); return r.ticket;
        }
        if(runs.size()>=CAPACITY||runs.values().stream().filter(r->r.owner.actor.equals(owner.actor)).count()>=PER_ACTOR)throw new IllegalStateException("COPILOT_CAPACITY");
        Ticket ticket=new Ticket(UUID.randomUUID(),request.conversationId(),request.requestId(),VERSION);
        runs.put(ticket.runId(),new Run(owner,identity,ticket,clock.instant().plus(TTL)));return ticket;
    }
    public void execute(Owner owner,UUID id,Request request,String digest,Runnable guard,Supplier<Answer> work){
        Run r;
        synchronized(this){r=owned(owner,id);if(!r.identity.equals(new Identity(request.conversationId(),request.requestId(),request.topic(),digest))||owner.scope()!=request.scope()||!Objects.equals(owner.caseId(),request.caseId()))throw denied();if(r.terminal||r.running)return;r.running=true;r.events.add(new Event(2,"status","در حال بررسی منابع مجاز",null));}
        Answer answer;
        try{guard.run();answer=Objects.requireNonNull(work.get());guard.run();}
        catch(SecurityException ex){synchronized(this){runs.remove(id,r);}throw ex;}
        catch(RuntimeException ex){answer=CopilotAnswers.unavailable("پردازش ناموفق بود؛ داده‌ای منتشر نشد.");try{guard.run();}catch(RuntimeException denied){synchronized(this){runs.remove(id,r);}throw denied;}}
        synchronized(this){if(runs.get(id)!=r||r.terminal||!clock.instant().isBefore(r.expires))return;r.events.add(new Event(3,"answer",null,answer));r.events.add(new Event(4,"done","پایان بررسی",null));r.terminal=true;r.running=false;}
    }
    public synchronized Page events(Owner owner,UUID id,int after){Run r=owned(owner,id);if(after<0||after>r.events.size())throw new IllegalArgumentException("COPILOT_CURSOR");return new Page(id,r.events.stream().filter(e->e.sequence()>after).toList(),r.terminal);}
    public synchronized void cancel(Owner owner,UUID id){Run r=owned(owner,id);if(!r.terminal){r.events.add(new Event(r.events.size()+1,"cancelled","پردازش لغو شد",null));r.terminal=true;r.running=false;}}
    public synchronized void clear(Owner owner,UUID id){Run r=owned(owner,id);runs.remove(id,r);}
    private Run owned(Owner owner,UUID id){purge();Run r=runs.get(id);if(r==null||!r.owner.equals(owner))throw denied();return r;}
    private void purge(){Instant now=clock.instant();runs.values().removeIf(r->!now.isBefore(r.expires));}
    private static SecurityException denied(){return new SecurityException("COPILOT_ACCESS_DENIED");}
}
