package com.sakhtyar.ukg.auto;
import java.nio.file.*;
import java.time.*;
import java.util.*;
public final class Auto04ApprovalFixture {
    static void yes(boolean value){if(!value)throw new AssertionError();}
    public static void verify()throws Exception{
        var dir=Files.createTempDirectory("ukg-approval-");
        try{
            Path key=dir.resolve("private"), pub=dir.resolve("public"), statement=dir.resolve("statement"), signed=dir.resolve("signed");
            PublicationApproval.main(new String[]{"keygen",key.toString(),pub.toString()});
            var now=Instant.now();String r="a".repeat(40),h="b".repeat(64),other="c".repeat(64);
            Files.writeString(statement,String.join("\t","UKG03-LOCAL-APPROVAL/1",r,h,h,h,h,other,h,Long.toString(now.minusSeconds(1).getEpochSecond()),Long.toString(now.plusSeconds(60).getEpochSecond()))+"\n");
            PublicationApproval.main(new String[]{"sign",key.toString(),statement.toString(),signed.toString(),"--confirm-reviewed-local-only"});
            yes(PublicationApproval.matches(signed.toString(),pub.toString(),r,h,h,h,now));
            yes(!PublicationApproval.matches(signed.toString(),pub.toString(),r,other,h,h,now));
            yes(!PublicationApproval.matches(signed.toString(),pub.toString(),r,h,h,h,now.plusSeconds(61)));
            Files.writeString(signed,Files.readString(signed).replace(r,"d".repeat(40)));
            yes(!PublicationApproval.matches(signed.toString(),pub.toString(),"d".repeat(40),h,h,h,now));
            yes(!PublicationApproval.matches("",pub.toString(),r,h,h,h,now));
        }finally{try(var files=Files.walk(dir)){for(Path p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{verify();System.out.println("AUTO04_APPROVAL_FIXTURE=PASS");}
}
