package com.sakhtyar.intelligence.application;
import com.sakhtyar.intelligence.domain.WorkflowDefinition;
import org.springframework.stereotype.Component;
import java.util.*;
@Component
public class WorkflowDagValidator {
    public void validate(WorkflowDefinition workflow) {
        if(workflow==null || !valid(workflow.id(),160) || !valid(workflow.version(),80)
                || workflow.steps()==null || workflow.steps().isEmpty() || workflow.steps().size()>32)
            throw new IllegalArgumentException("WORKFLOW_DEFINITION_INVALID");
        Map<String,List<String>> graph=new LinkedHashMap<>();
        for (var s:workflow.steps()) {
            if(s==null || s.id()==null || !s.id().matches("[A-Za-z0-9_-]{1,80}") ||
                s.componentId()==null || !s.componentId().matches("[A-Za-z0-9_.-]{1,100}") ||
                s.dependsOn()==null || s.dependsOn().size()>32 ||
                s.dependsOn().stream().anyMatch(d->d==null || !d.matches("[A-Za-z0-9_-]{1,80}")) ||
                new HashSet<>(s.dependsOn()).size()!=s.dependsOn().size() ||
                (s.componentVersion()!=null && !valid(s.componentVersion(),80)) ||
                s.timeoutSeconds()<1 || s.timeoutSeconds()>300 ||
                (s.dependsOn().isEmpty() && s.condition()!=WorkflowDefinition.Condition.ALL_SUCCESS))
                throw new IllegalArgumentException("WORKFLOW_STEP_INVALID");
            if(graph.put(s.id(), List.copyOf(s.dependsOn()))!=null)
                throw new IllegalArgumentException("WORKFLOW_DUPLICATE_STEP");
        }
        Set<String> visiting=new HashSet<>(), done=new HashSet<>();
        for(String n:graph.keySet()) visit(n,graph,visiting,done);
    }
    public List<List<WorkflowDefinition.Step>> levels(WorkflowDefinition workflow){
        validate(workflow);
        var levels=new ArrayList<List<WorkflowDefinition.Step>>(); var done=new HashSet<String>();
        while(done.size()<workflow.steps().size()){
            var ready=workflow.steps().stream().filter(s->!done.contains(s.id()) && done.containsAll(s.dependsOn())).toList();
            if(ready.isEmpty()) throw new IllegalArgumentException("WORKFLOW_CYCLE");
            levels.add(ready);ready.forEach(s->done.add(s.id()));
        }
        return List.copyOf(levels);
    }
    private static boolean valid(String s,int max){return s!=null && s.length()<=max && s.matches("[A-Za-z0-9_.-]+");}
    private void visit(String n, Map<String,List<String>> g, Set<String> visiting, Set<String> done){
        if(done.contains(n))return;
        if(!g.containsKey(n))throw new IllegalArgumentException("WORKFLOW_UNKNOWN_DEPENDENCY");
        if(!visiting.add(n))throw new IllegalArgumentException("WORKFLOW_CYCLE");
        for(String d:g.get(n))visit(d,g,visiting,done);
        visiting.remove(n);done.add(n);
    }
}
