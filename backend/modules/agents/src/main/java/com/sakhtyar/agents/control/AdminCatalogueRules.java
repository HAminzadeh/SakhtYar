package com.sakhtyar.agents.control;

import com.sakhtyar.agents.provider.AiRoutingPolicy;
import java.math.BigDecimal;
import java.net.URI;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Validates the existing create-only catalogue API; no connection or credential storage. */
public final class AdminCatalogueRules {
    private AdminCatalogueRules(){}
    public static void provider(String code,String name,String type,String url,boolean enabled,String environment,int priority,int timeout){
        String env=environment==null||environment.isBlank()?"LOCAL":environment.strip();
        if(!code(code,80)||!text(name,200)||!code(type,40)||!code(env,30)||priority<0||priority>10000||timeout<1||timeout>300||enabled&&!"LOCAL".equals(env))throw invalid();
        if(url!=null&&!url.isBlank())try{if(url.length()>1000)throw invalid();URI u=URI.create(url.strip());if(u.getHost()==null||u.getUserInfo()!=null||u.getRawQuery()!=null||u.getRawFragment()!=null||!("https".equals(u.getScheme())||AiRoutingPolicy.loopback(u))||"LOCAL".equals(env)&&!AiRoutingPolicy.loopback(u))throw invalid();}catch(IllegalArgumentException ex){throw invalid();}
    }
    public static void model(UUID provider,String code,String name,String model,Integer context,Integer output,BigDecimal temperature,BigDecimal inputPrice,BigDecimal outputPrice){
        if(provider==null||!code(code,160)||!text(name,240)||!text(model,128)||model.codePoints().anyMatch(Character::isWhitespace)
                ||context!=null&&(context<2||context>2_097_152)||output!=null&&(output<1||output>2_097_152)||context!=null&&output!=null&&output>=context
                ||temperature!=null&&(temperature.signum()<0||temperature.compareTo(BigDecimal.valueOf(2))>0||temperature.scale()>3||temperature.scale()<-1||temperature.precision()>8)
                ||!price(inputPrice)||!price(outputPrice))throw invalid();
    }
    private static boolean price(BigDecimal n){return n==null||n.signum()>=0&&n.scale()>=-12&&n.scale()<=6&&n.precision()<=24&&(long)n.precision()-n.scale()<=12;}
    private static boolean code(String s,int max){return s!=null&&s.length()<=max&&s.strip().matches("[A-Za-z0-9][A-Za-z0-9._-]*");}
    private static boolean text(String s,int max){return s!=null&&!s.isBlank()&&s.length()<=max&&s.codePoints().noneMatch(Character::isISOControl);}
    private static ResponseStatusException invalid(){return new ResponseStatusException(HttpStatus.BAD_REQUEST,"AI_CATALOGUE_CONFIG_INVALID");}
}
