package com.contractbuilder.core;

import com.sun.source.tree.*;
import com.sun.source.util.TreeScanner;
import java.util.*;

/** Deliberately bounded syntax inspection: no target execution, data flow or symbol resolution. */
final class ResponseAnalyzer {
    record Outcome(String code, boolean body, String evidence) {}
    record Thrown(String type, String status) {}
    record Result(List<Outcome> outcomes, List<Thrown> thrown, boolean unknownReturn) {}
    private static final Map<String,String> STATUS = Map.ofEntries(
            Map.entry("CONTINUE","100"),Map.entry("OK","200"),Map.entry("CREATED","201"),
            Map.entry("ACCEPTED","202"),Map.entry("NON_AUTHORITATIVE_INFORMATION","203"),
            Map.entry("NO_CONTENT","204"),Map.entry("RESET_CONTENT","205"),Map.entry("PARTIAL_CONTENT","206"),
            Map.entry("MOVED_PERMANENTLY","301"),Map.entry("FOUND","302"),Map.entry("SEE_OTHER","303"),
            Map.entry("NOT_MODIFIED","304"),Map.entry("TEMPORARY_REDIRECT","307"),Map.entry("PERMANENT_REDIRECT","308"),
            Map.entry("BAD_REQUEST","400"),Map.entry("UNAUTHORIZED","401"),Map.entry("FORBIDDEN","403"),
            Map.entry("NOT_FOUND","404"),Map.entry("METHOD_NOT_ALLOWED","405"),Map.entry("NOT_ACCEPTABLE","406"),
            Map.entry("CONFLICT","409"),Map.entry("GONE","410"),Map.entry("PRECONDITION_FAILED","412"),
            Map.entry("PAYLOAD_TOO_LARGE","413"),Map.entry("UNSUPPORTED_MEDIA_TYPE","415"),
            Map.entry("UNPROCESSABLE_ENTITY","422"),Map.entry("UNPROCESSABLE_CONTENT","422"),
            Map.entry("TOO_MANY_REQUESTS","429"),Map.entry("INTERNAL_SERVER_ERROR","500"),
            Map.entry("NOT_IMPLEMENTED","501"),Map.entry("BAD_GATEWAY","502"),Map.entry("SERVICE_UNAVAILABLE","503"),
            Map.entry("GATEWAY_TIMEOUT","504"));
    private static final Map<String,String> FACTORY = Map.of(
            "ok","200","created","201","accepted","202","noContent","204","badRequest","400",
            "notFound","404","unprocessableEntity","422","unprocessableContent","422","internalServerError","500");
    private static final Set<String> CHAIN = Set.of("body","build","header","headers","location","contentType","contentLength",
            "eTag","lastModified","cacheControl","varyBy","allow");
    static String simple(String s) { return s.substring(s.lastIndexOf('.')+1); }

    static String status(ExpressionTree expr) {
        if(expr==null) return null;
        if(expr instanceof ParenthesizedTree p) return status(p.getExpression());
        if(expr instanceof LiteralTree l && l.getValue() instanceof Number n) {
            int code=n.intValue(); return code>=100&&code<=599&&n.doubleValue()==code?Integer.toString(code):null;
        }
        if(expr instanceof MemberSelectTree m && (simple(m.getExpression().toString()).equals("HttpStatus")))
            return STATUS.get(m.getIdentifier().toString());
        if(expr instanceof IdentifierTree i) return STATUS.get(i.getName().toString()); // possible static import
        if(expr instanceof MethodInvocationTree call && call.getMethodSelect() instanceof MemberSelectTree m
                && Set.of("HttpStatus","HttpStatusCode").contains(simple(m.getExpression().toString()))
                && m.getIdentifier().contentEquals("valueOf") && call.getArguments().size()==1)
            return status(call.getArguments().getFirst());
        return null;
    }

    static Result analyze(MethodTree method) {
        List<Outcome> outcomes=new ArrayList<>();
        List<Thrown> thrown=new ArrayList<>();
        boolean[] unknown={false};
        new TreeScanner<Void,Void>() {
            @Override public Void visitReturn(ReturnTree node,Void unused) {
                collect(node.getExpression(),outcomes,unknown); return null;
            }
            @Override public Void visitThrow(ThrowTree node,Void unused) {
                if(node.getExpression() instanceof NewClassTree n) {
                    String type=n.getIdentifier().toString();
                    String status=simple(type).equals("ResponseStatusException")&&!n.getArguments().isEmpty()
                            ?status(n.getArguments().getFirst()):null;
                    thrown.add(new Thrown(type,status));
                } else unknown[0]=true;
                return null;
            }
            @Override public Void visitLambdaExpression(LambdaExpressionTree n,Void p) { return null; }
            @Override public Void visitClass(ClassTree n,Void p) { return null; }
            @Override public Void visitMethod(MethodTree n,Void p) { return null; }
        }.scan(method.getBody(),null);
        return new Result(List.copyOf(new LinkedHashSet<>(outcomes)),List.copyOf(new LinkedHashSet<>(thrown)),unknown[0]);
    }

    private static void collect(ExpressionTree expr,List<Outcome> out,boolean[] unknown) {
        if(expr instanceof ParenthesizedTree p) { collect(p.getExpression(),out,unknown); return; }
        if(expr instanceof ConditionalExpressionTree c) { collect(c.getTrueExpression(),out,unknown); collect(c.getFalseExpression(),out,unknown); return; }
        Outcome result=outcome(expr);
        if(result!=null) out.add(result); else unknown[0]=true;
    }

    private static Outcome outcome(ExpressionTree expr) {
        if(expr instanceof NewClassTree n) {
            String name=n.getIdentifier().toString().replaceAll("<.*>","");
            if(!simple(name).equals("ResponseEntity")||n.getArguments().isEmpty()) return null;
            String code=status(n.getArguments().getLast());
            if(code==null) return null;
            // A two-argument constructor can be headers+status rather than body+status.
            boolean body=n.getArguments().size()>=2&&!n.getArguments().getFirst().toString().equals("null");
            return new Outcome(code,body,"ResponseEntity constructor");
        }
        if(!(expr instanceof MethodInvocationTree call)||!(call.getMethodSelect() instanceof MemberSelectTree select)) return null;
        String name=select.getIdentifier().toString();
        ExpressionTree target=select.getExpression();
        if(simple(target.toString()).equals("ResponseEntity")) {
            String code=FACTORY.get(name);
            if(name.equals("status")&&call.getArguments().size()==1) code=status(call.getArguments().getFirst());
            if(code==null) return null;
            boolean body=name.equals("ok")&&call.getArguments().size()==1&&!call.getArguments().getFirst().toString().equals("null");
            return new Outcome(code,body,"ResponseEntity."+name);
        }
        if(!CHAIN.contains(name)) return null;
        Outcome base=outcome(target);
        if(base==null) return null;
        boolean body=name.equals("body")&&!call.getArguments().isEmpty()&&!call.getArguments().getFirst().toString().equals("null")
                ||!name.equals("build")&&!name.equals("body")&&base.body;
        return new Outcome(base.code,body,base.evidence+"."+name);
    }
}
