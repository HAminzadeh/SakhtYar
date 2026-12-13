package com.sakhtyar.intelligence.application;
import com.sakhtyar.intelligence.domain.IntelligenceComponent;
import org.springframework.stereotype.Component;
import java.util.*;
@Component
public class ComponentRegistry {
    private final Map<String, IntelligenceComponent> components;
    private final Map<String,IntelligenceComponent.ComponentDescriptor> descriptors;
    public ComponentRegistry(List<IntelligenceComponent> discovered) {
        Map<String,IntelligenceComponent> entries=new LinkedHashMap<>();
        Map<String,IntelligenceComponent.ComponentDescriptor> versions=new LinkedHashMap<>();
        for(var c:discovered){
            var d=Objects.requireNonNull(c).descriptor();
            if(d==null || d.id()==null || !d.id().matches("[A-Za-z0-9_.-]{1,100}") ||
                    !valid(d.version()) || !valid(d.inputType()) || !valid(d.outputType()) || entries.putIfAbsent(d.id(),c)!=null)
                throw new IllegalStateException("WORKFLOW_COMPONENT_DESCRIPTOR_INVALID_OR_DUPLICATE");
            versions.put(d.id(),d);
        }
        components=Collections.unmodifiableMap(entries);descriptors=Collections.unmodifiableMap(versions);
    }
    private static boolean valid(String s){return s!=null && !s.isBlank() && s.length()<=160;}
    public Optional<IntelligenceComponent> find(String id) {
        var c=components.get(id);
        if(c!=null && !Objects.equals(descriptors.get(id),c.descriptor()))throw new IllegalStateException("WORKFLOW_COMPONENT_DESCRIPTOR_CHANGED");
        return Optional.ofNullable(c);
    }
    public Collection<IntelligenceComponent.ComponentDescriptor> descriptors() { return List.copyOf(descriptors.values()); }
}
