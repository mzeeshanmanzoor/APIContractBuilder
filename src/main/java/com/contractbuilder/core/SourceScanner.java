package com.contractbuilder.core;

import com.sun.source.tree.*;
import com.sun.source.util.JavacTask;

import javax.lang.model.element.Modifier;
import javax.tools.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Syntax-only inspection. The target project is never built, loaded or executed. */
public final class SourceScanner {
    private static final Set<String> SKIP_DIRS = Set.of(
            ".git", ".idea", ".gradle", ".mvn", "target", "build", "out",
            "node_modules", "generated", "generated-sources", "test", "tests", ".svn");
    private static final Map<String, String> MAPPINGS = Map.of(
            "GetMapping","get", "PostMapping","post", "PutMapping","put",
            "PatchMapping","patch", "DeleteMapping","delete");
    private static final Set<String> HTTP = Set.of("get","post","put","patch","delete","head","options","trace");
    private static final Pattern PATH_VAR = Pattern.compile("\\{([^{}:]+)(?::[^{}]+)?}");
    private static final int MAX_FILES = 10_000;
    private static final long MAX_FILE_BYTES = 2_000_000L;
    private static final long MAX_TOTAL_BYTES = 100_000_000L;
    private static final int MAX_WARNINGS = 250;
    private static final String JSON = "application/json";
    private static final Object MISSING = new Object();

    public record ScanOutput(Map<String,Object> contract, List<String> warnings, int endpointCount) {}
    private record SourceType(String qualifiedName, CompilationUnitTree unit, ClassTree tree) {}
    private record Routes(List<String> paths, List<String> methods, List<String> consumes, List<String> produces) {}

    private final Map<String,SourceType> types = new TreeMap<>();
    private final Map<String,List<SourceType>> bySimpleName = new HashMap<>();
    private final Map<String,Object> schemas = new TreeMap<>();
    private final Set<String> warnings = new LinkedHashSet<>();
    private final Map<String,Object> securitySchemes = new TreeMap<>();
    private final List<AdviceHandler> adviceHandlers = new ArrayList<>();
    private record AdviceHandler(SourceType owner, MethodTree method, Set<String> exceptions, boolean local) {}


    public ScanOutput scan(Path sourceRoot, String title, String apiVersion, String serverUrl) throws IOException {
        types.clear(); bySimpleName.clear(); schemas.clear(); warnings.clear(); securitySchemes.clear(); adviceHandlers.clear();
        Path root = sourceRoot.toRealPath();
        if (!Files.isDirectory(root)) throw new IllegalArgumentException("Project path must be a directory.");
        List<Path> files = collect(root);
        if (files.isEmpty()) throw new IllegalArgumentException("No Java source files found. Select a project or source directory.");
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) throw new IllegalStateException("A full Java 21 JDK is required, not a JRE.");
        List<CompilationUnitTree> units = new ArrayList<>();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (StandardJavaFileManager fm = compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            JavacTask task = (JavacTask) compiler.getTask(null, fm, diagnostics,
                    List.of("-proc:none", "-source", "21"), null, fm.getJavaFileObjectsFromPaths(files));
            task.parse().forEach(units::add);
            List<String> errors = diagnostics.getDiagnostics().stream()
                    .filter(d -> d.getKind() == Diagnostic.Kind.ERROR)
                    .limit(5).map(d -> (d.getSource() == null ? "" : Path.of(d.getSource().toUri()).getFileName()+":"+d.getLineNumber()+" ")
                            + d.getMessage(Locale.ROOT)).toList();
            if (!errors.isEmpty()) throw new IllegalArgumentException("Source parse failed; previous contract retained: " + String.join("; ", errors));
            for (CompilationUnitTree unit : units) {
                String pkg = unit.getPackageName() == null ? "" : unit.getPackageName().toString()+".";
                for (Tree decl : unit.getTypeDecls()) if (decl instanceof ClassTree cls) index(unit, cls, pkg);
            }
        }
        indexAdvice();
        indexSecurity();
        Map<String,Object> paths = new TreeMap<>();
        int count = 0;
        for (SourceType type : types.values()) {
            boolean rest = has(type.tree.getModifiers(), "RestController");
            boolean mvc = has(type.tree.getModifiers(), "Controller");
            if (!rest && !mvc) continue;
            boolean responseBody = rest || has(type.tree.getModifiers(), "ResponseBody");
            AnnotationTree classMapping = annotation(type.tree.getModifiers(), "RequestMapping");
            Routes base = routes(classMapping, type, true);
            for (Tree member : type.tree.getMembers()) {
                if (!(member instanceof MethodTree method)) continue;
                if (!responseBody && !has(method.getModifiers(), "ResponseBody")) continue;
                AnnotationTree mapping = method.getModifiers().getAnnotations().stream()
                        .filter(a -> MAPPINGS.containsKey(simple(a.getAnnotationType().toString()))
                                || simple(a.getAnnotationType().toString()).equals("RequestMapping")).findFirst().orElse(null);
                if (mapping == null) continue;
                Routes route = routes(mapping, type, false);
                List<String> verbs = route.methods.isEmpty() ? base.methods : route.methods;
                if (!base.methods.isEmpty() && !route.methods.isEmpty())
                    verbs = verbs.stream().filter(base.methods::contains).toList();
                if (verbs.isEmpty()) {
                    warn(label(type,method)+": no explicit supported HTTP method; skipped.");
                    continue;
                }
                String operationBase = type.qualifiedName.replace('.','_') + "_" + method.getName();
                int variant = 0;
                for (String prefix : base.paths) for (String suffix : route.paths) for (String verb : verbs) {
                    String path = joinPath(prefix, suffix);
                    if (path == null) {
                        warn(label(type,method)+": unresolved or unsupported URI template; skipped.");
                        continue;
                    }
                    @SuppressWarnings("unchecked")
                    Map<String,Object> pathItem = (Map<String,Object>) paths.computeIfAbsent(path, k -> new TreeMap<>());
                    if (pathItem.containsKey(verb)) {
                        warn("Duplicate/conditional mapping "+verb.toUpperCase(Locale.ROOT)+" "+path+"; first operation retained.");
                        continue;
                    }
                    String id = operationBase + "_" + verb + "_" + Integer.toUnsignedString(path.hashCode(),16) + (variant++ == 0 ? "" : "_"+variant);
                    List<String> consumes = route.consumes.isEmpty() ? base.consumes : route.consumes;
                    List<String> produces = route.produces.isEmpty() ? base.produces : route.produces;
                    pathItem.put(verb, operation(type, method, path, verb, id, consumes, produces));
                    count++;
                }
            }
        }
        if (count == 0) warn("No supported REST operations found. Review controller annotations and scanner limitations.");
        Map<String,Object> result = obj("openapi","3.0.3","info",obj("title",title,"version",apiVersion),
                "paths",paths,"components",obj("schemas",new TreeMap<>(schemas)));
        if (serverUrl != null && !serverUrl.isBlank()) result.put("servers",List.of(obj("url",serverUrl)));
        if(!securitySchemes.isEmpty()) result.put("components",obj("schemas",new TreeMap<>(schemas),"securitySchemes",new TreeMap<>(securitySchemes)));
        List<Map<String,Object>> globalSecurity=globalSecurity();
        if(globalSecurity!=null) result.put("security",globalSecurity);
        ContractQuality.addExamples(result);
        return new ScanOutput(result, List.copyOf(warnings), count);
    }

    private List<Path> collect(Path root) throws IOException {
        List<Path> candidates = new ArrayList<>();
        long[] totalBytes = {0};
        Files.walkFileTree(root, EnumSet.noneOf(FileVisitOption.class), 50, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a) {
                if (!dir.equals(root) && (SKIP_DIRS.contains(dir.getFileName().toString()) || Files.isSymbolicLink(dir)))
                    return FileVisitResult.SKIP_SUBTREE;
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes a) throws IOException {
                if (a.isRegularFile() && file.toString().endsWith(".java") && !Files.isSymbolicLink(file)) {
                    if (a.size() > MAX_FILE_BYTES) throw new IOException("Java source exceeds 2 MB: " + file.getFileName());
                    totalBytes[0] += a.size();
                    if (totalBytes[0] > MAX_TOTAL_BYTES || candidates.size() >= MAX_FILES)
                        throw new IOException("Scan limit exceeded (10,000 Java files or 100 MB). Select a module or source directory.");
                    candidates.add(file);
                }
                return FileVisitResult.CONTINUE;
            }
        });
        // If Maven/Gradle main Java trees are present, avoid examples and unrelated sources.
        boolean standard = candidates.stream().anyMatch(p -> isMainJava(root.relativize(p)));
        return candidates.stream().filter(p -> !standard || isMainJava(root.relativize(p))).sorted().toList();
    }

    private boolean isMainJava(Path p) {
        for (int i=0;i+2<p.getNameCount();i++)
            if (p.getName(i).toString().equals("src") && p.getName(i+1).toString().equals("main")
                    && p.getName(i+2).toString().equals("java")) return true;
        return false;
    }

    private void index(CompilationUnitTree unit, ClassTree cls, String prefix) {
        String name = cls.getSimpleName().toString();
        if (name.isBlank()) return;
        String qualified = prefix + name;
        SourceType source = new SourceType(qualified,unit,cls);
        if (types.putIfAbsent(qualified,source) != null) {
            warn("Duplicate source type "+qualified+"; first definition retained.");
            return;
        }
        bySimpleName.computeIfAbsent(name,k->new ArrayList<>()).add(source);
        for (Tree member:cls.getMembers()) if (member instanceof ClassTree nested) index(unit,nested,qualified+".");
    }

    private Routes routes(AnnotationTree a, SourceType owner, boolean classLevel) {
        if (a == null) return new Routes(List.of(""),List.of(),List.of(),List.of());
        Map<String,ExpressionTree> args = arguments(a);
        ExpressionTree expr = args.getOrDefault("path", args.get("value"));
        List<String> paths;
        if (expr == null) paths = List.of("");
        else {
            paths = strings(expr, owner);
            if (paths.isEmpty()) { warn(owner.qualifiedName+": non-literal mapping path; skipped."); paths = List.of(); }
        }
        String name = simple(a.getAnnotationType().toString());
        List<String> methods = new ArrayList<>();
        if (MAPPINGS.containsKey(name)) methods.add(MAPPINGS.get(name));
        else if (args.containsKey("method")) {
            for (ExpressionTree item : values(args.get("method"))) {
                String verb = simple(item.toString()).toLowerCase(Locale.ROOT);
                if (HTTP.contains(verb)) methods.add(verb);
            }
        }
        if (args.containsKey("headers") || args.containsKey("params"))
            warn(owner.qualifiedName+": mapping header/parameter conditions require manual review.");
        List<String> consumes = media(args.get("consumes"), owner);
        List<String> produces = media(args.get("produces"), owner);
        return new Routes(paths,methods,consumes,produces);
    }

    private List<String> media(ExpressionTree t, SourceType owner) {
        if (t == null) return List.of();
        List<String> result = new ArrayList<>();
        for (ExpressionTree e : values(t)) {
            String s = literalString(e,owner,new HashSet<>());
            if (s == null) s = switch (simple(e.toString())) {
                case "APPLICATION_JSON_VALUE" -> JSON;
                case "APPLICATION_XML_VALUE" -> "application/xml";
                case "TEXT_PLAIN_VALUE" -> "text/plain";
                case "MULTIPART_FORM_DATA_VALUE" -> "multipart/form-data";
                case "APPLICATION_FORM_URLENCODED_VALUE" -> "application/x-www-form-urlencoded";
                case "APPLICATION_OCTET_STREAM_VALUE" -> "application/octet-stream";
                default -> null;
            };
            if (s != null && !s.isBlank() && !s.startsWith("!")) result.add(s);
            else warn(owner.qualifiedName+": unsupported media type expression "+e);
        }
        return result;
    }

    private Map<String,Object> operation(SourceType owner, MethodTree method, String path, String verb,
                                         String id, List<String> consumes, List<String> produces) {
        String methodName = method.getName().toString();
        String summary = methodName.replaceAll("([a-z0-9])([A-Z])","$1 $2").replace('_',' ');
        if (!summary.isEmpty()) summary = Character.toUpperCase(summary.charAt(0))+summary.substring(1);
        Map<String,Object> operation = obj("operationId",id,"summary",summary,
                "tags",List.of(owner.tree.getSimpleName().toString()));
        AnnotationTree documented = annotation(method.getModifiers(),"Operation");
        if (documented != null) {
            String explicit = literalString(arguments(documented).get("summary"),owner,new HashSet<>());
            String description = literalString(arguments(documented).get("description"),owner,new HashSet<>());
            if (explicit != null && !explicit.isBlank()) { operation.put("summary",explicit); operation.put("x-source-summary",true); }
            if (description != null && !description.isBlank()) operation.put("description",description);
        }
        List<Map<String,Object>> parameters = new ArrayList<>();
        Set<String> pathParams = new HashSet<>();
        Map<String,Object> requestBody = null;
        for (VariableTree param : method.getParameters()) {
            AnnotationTree body = annotation(param.getModifiers(),"RequestBody");
            Map<String,Object> paramSchema;
            if (body != null) {
                if (requestBody != null) { warn(label(owner,method)+": multiple request bodies; first retained."); continue; }
                paramSchema = schema(param.getType(),owner);
                applyValidation(paramSchema,param.getModifiers(),owner);
                requestBody = obj("required",boolArg(body,"required",true),"content",content(consumes,JSON,paramSchema));
                continue;
            }
            if (has(param.getModifiers(),"RequestPart") || has(param.getModifiers(),"ModelAttribute")) {
                warn(label(owner,method)+": multipart/model attribute binding requires manual review.");
                continue;
            }
            String in = null;
            AnnotationTree binding = annotation(param.getModifiers(),"PathVariable");
            if (binding != null) in = "path";
            else if ((binding=annotation(param.getModifiers(),"RequestParam")) != null) in = "query";
            else if ((binding=annotation(param.getModifiers(),"RequestHeader")) != null) in = "header";
            else if ((binding=annotation(param.getModifiers(),"CookieValue")) != null) in = "cookie";
            if (in == null) continue;
            Map<String,ExpressionTree> attrs = arguments(binding);
            String name = literalString(attrs.getOrDefault("name",attrs.get("value")),owner,new HashSet<>());
            if (name == null || name.isBlank()) name = param.getName().toString();
            if (in.equals("path") && !path.contains("{"+name+"}")) {
                warn(label(owner,method)+": path variable "+name+" absent from "+path+"; skipped for this route.");
                continue;
            }
            boolean required = in.equals("path") || (boolArg(binding,"required",true)
                    && !attrs.containsKey("defaultValue") && !simple(baseType(param.getType())).equals("Optional"));
            paramSchema = schema(param.getType(),owner);
            applyValidation(paramSchema,param.getModifiers(),owner);
            String defaultValue = literalString(attrs.get("defaultValue"),owner,new HashSet<>());
            if (defaultValue != null) {
                Object val = typedDefault(defaultValue,paramSchema);
                if (val != MISSING) paramSchema.put("default",val);
            }
            parameters.add(obj("name",name,"in",in,"required",required,"schema",paramSchema));
            if (in.equals("path")) pathParams.add(name);
        }
        Matcher matcher = PATH_VAR.matcher(path);
        while(matcher.find()) {
            String name = matcher.group(1);
            if(!pathParams.contains(name)) {
                parameters.add(obj("name",name,"in","path","required",true,"schema",obj("type","string")));
                warn(label(owner,method)+": URI variable "+name+" inferred as string; review.");
            }
        }
        if (!parameters.isEmpty()) operation.put("parameters",parameters);
        if (requestBody != null) {
            if (verb.equals("get") || verb.equals("head")) warn(label(owner,method)+": request body on GET/HEAD may be ignored by OpenAPI 3.0 tools.");
            operation.put("requestBody",requestBody);
        }
        operation.put("responses",responses(owner,method,verb,produces));
        applySecurity(operation,owner,method,documented);
        return operation;
    }

    private Map<String,Object> responses(SourceType owner,MethodTree method,String verb,List<String> produces) {
        Map<String,Object> result=new TreeMap<>();
        Tree returnType=method.getReturnType();
        boolean entity=Set.of("ResponseEntity","HttpEntity").contains(simple(baseType(returnType)));
        String annotated=responseStatus(method.getModifiers(),owner);
        if(annotated==null) annotated=responseStatus(owner.tree.getModifiers(),owner);
        ResponseAnalyzer.Result analysis=ResponseAnalyzer.analyze(method);
        for(ResponseAnalyzer.Outcome outcome:analysis.outcomes()) {
            Map<String,Object> response=makeResponse(outcome.code(),outcome.body()?returnType:null,owner,verb,produces,"return expression");
            mergeResponse(result,outcome.code(),response);
        }
        boolean fallback=result.isEmpty() || analysis.unknownReturn();
        if(fallback) {
            String code=annotated!=null?annotated:entity?"default":"200";
            if(entity && annotated==null) warn(label(owner,method)+": unresolved ResponseEntity return; default response retained instead of guessing status.");
            mergeResponse(result,code,makeResponse(code,returnType,owner,verb,produces,annotated!=null?"@ResponseStatus":entity?"unresolved return":"signature default"));
        }
        if(!analysis.thrown().isEmpty()&&method.getBody()!=null&&method.getBody().toString().contains("catch ("))
            warn(label(owner,method)+": caught exceptions may not escape the method; review inferred exception responses.");
        if(entity&&!analysis.outcomes().isEmpty()&&annotated!=null&&!result.containsKey(annotated))
            warn(label(owner,method)+": @ResponseStatus differs from explicit ResponseEntity status; review precedence.");
        for(ResponseAnalyzer.Thrown thrown:analysis.thrown()) {
            if(thrown.status()!=null) {
                mergeResponse(result,thrown.status(),makeResponse(thrown.status(),null,owner,verb,produces,"direct ResponseStatusException"));
                continue;
            }
            AdviceHandler handler=handler(owner,thrown.type());
            if(handler!=null) {
                var h=handler;
                ResponseAnalyzer.Result observed=ResponseAnalyzer.analyze(h.method);
                String code=responseStatus(h.method.getModifiers(),h.owner);
                for(var outcome:observed.outcomes())
                    mergeResponse(result,outcome.code(),makeResponse(outcome.code(),outcome.body()?h.method.getReturnType():null,h.owner,verb,List.of(),"exception handler"));
                if((observed.outcomes().isEmpty()||observed.unknownReturn()) && code!=null)
                    mergeResponse(result,code,makeResponse(code,h.method.getReturnType(),h.owner,verb,List.of(),"exception handler @ResponseStatus"));
                if(observed.outcomes().isEmpty() && code==null)
                    warn(label(owner,method)+": exception handler for "+thrown.type()+" has unresolved response status.");
            } else {
                SourceType exception=resolve(thrown.type(),owner);
                String code=exception==null?null:responseStatus(exception.tree.getModifiers(),exception);
                if(code!=null) mergeResponse(result,code,makeResponse(code,null,owner,verb,List.of(),"exception @ResponseStatus"));
            }
        }
        List<AnnotationTree> explicit=annotations(method.getModifiers(),"ApiResponse","ApiResponses");
        AnnotationTree op=annotation(method.getModifiers(),"Operation");
        explicit.addAll(annotationValues(arguments(op).get("responses")));
        boolean explicitSuccess=explicit.stream().anyMatch(a->{
            String code=literalString(arguments(a).get("responseCode"),owner,new HashSet<>());
            return code!=null&&code.matches("2[0-9X]{2}");
        });
        if(explicitSuccess&&analysis.outcomes().isEmpty()&&annotated==null) {
            if(result.containsKey("200")&&map(result.get("200")).get("x-response-source").equals("signature default")) result.remove("200");
            if(result.containsKey("default")&&Objects.equals(map(result.get("default")).get("x-response-source"),"unresolved return")) result.remove("default");
        }
        for(AnnotationTree api:explicit) {
            Map<String,ExpressionTree> attrs=arguments(api);
            String code=literalString(attrs.get("responseCode"),owner,new HashSet<>());
            if(code==null) code="default";
            if(!code.matches("[1-5](?:[0-9]{2}|XX)|default")) { warn(label(owner,method)+": invalid @ApiResponse status "+code); continue; }
            Map<String,Object> response=new LinkedHashMap<>(map(result.get(code)));
            if(response.isEmpty()) response=makeResponse(code,code.startsWith("2")?returnType:null,owner,verb,produces,"@ApiResponse");
            String desc=literalString(attrs.get("description"),owner,new HashSet<>());
            if(desc!=null&&!desc.isBlank()) response.put("description",desc);
            response.put("x-response-source","@ApiResponse");
            if(attrs.containsKey("content")) {
                Map<String,Object> declared=new TreeMap<>();
                for(AnnotationTree c:annotationValues(attrs.get("content"))) {
                    Map<String,ExpressionTree> ca=arguments(c);
                    String media=literalString(ca.get("mediaType"),owner,new HashSet<>());
                    Map<String,Object> contentSchema=annotationSchema(ca.get("schema"),owner);
                    if(ca.get("array") instanceof AnnotationTree ar) {
                        Map<String,Object> item=annotationSchema(arguments(ar).get("schema"),owner);
                        if(item!=null) contentSchema=obj("type","array","items",item);
                    }
                    if(contentSchema!=null) declared.put(media==null||media.isBlank()?JSON:media,obj("schema",contentSchema));
                    else if(media!=null&&!media.isBlank()) declared.put(media,obj("schema",obj("type","object")));
                }
                if(declared.isEmpty()) response.remove("content");
                else if(!noContent(code,verb)) response.put("content",declared);
            }
            if(attrs.containsKey("ref")) warn(label(owner,method)+": @ApiResponse ref requires runtime OpenAPI resolution.");
            result.put(code,response);
        }
        if(result.isEmpty()) result.put("default",obj("description","Unresolved response","x-response-source","unresolved"));
        return result;
    }

    private Map<String,Object> makeResponse(String code,Tree responseType,SourceType owner,String verb,List<String> produces,String evidence) {
        Map<String,Object> r=obj("description",switch(code) {
            case "200" -> "OK"; case "201" -> "Created"; case "202" -> "Accepted"; case "204" -> "No content";
            case "400" -> "Bad request"; case "401" -> "Unauthorized"; case "403" -> "Forbidden";
            case "404" -> "Not found"; case "409" -> "Conflict"; case "422" -> "Unprocessable content";
            case "500" -> "Internal server error"; case "default" -> "Response status requires review"; default -> "HTTP "+code;
        },"x-response-source",evidence);
        if(responseType!=null&&!isVoid(responseType)&&!noContent(code,verb)) {
            Map<String,Object> schema=schema(responseType,owner);
            if(!Boolean.TRUE.equals(schema.get("x-no-body"))) r.put("content",content(produces,JSON,schema));
        }
        return r;
    }

    private boolean noContent(String code,String verb) {
        return verb.equals("head")||code.startsWith("1")||Set.of("204","205","304").contains(code);
    }
    private void mergeResponse(Map<String,Object> responses,String code,Map<String,Object> incoming) {
        if(!responses.containsKey(code)) { responses.put(code,incoming); return; }
        Map<String,Object> previous=map(responses.get(code));
        if(!previous.containsKey("content")&&incoming.containsKey("content")) previous.put("content",incoming.get("content"));
        else if(previous.containsKey("content")&&incoming.containsKey("content")&&!Objects.equals(previous.get("content"),incoming.get("content")))
            warn("Multiple response shapes for HTTP "+code+"; first retained, review response schema.");
    }

    private String responseStatus(ModifiersTree mods,SourceType owner) {
        AnnotationTree a=annotation(mods,"ResponseStatus");
        if(a==null) return null;
        Map<String,ExpressionTree> attrs=arguments(a);
        ExpressionTree expr=attrs.getOrDefault("code",attrs.get("value"));
        if(expr==null) return "500";
        String code=ResponseAnalyzer.status(expr);
        if(code==null) { warn(owner.qualifiedName+": unresolved @ResponseStatus; default used."); return "default"; }
        return code;
    }
    private void indexAdvice() {
        for(SourceType type:types.values()) {
            AnnotationTree advice=annotation(type.tree.getModifiers(),"RestControllerAdvice");
            if(advice==null) advice=annotation(type.tree.getModifiers(),"ControllerAdvice");
            boolean local=has(type.tree.getModifiers(),"RestController")||has(type.tree.getModifiers(),"Controller");
            if(advice==null&&!local) continue;
            if(advice!=null&&!arguments(advice).isEmpty()&&!arguments(advice).keySet().equals(Set.of("name"))) {
                warn(type.qualifiedName+": scoped controller advice not automatically applied; review applicability."); continue;
            }
            for(Tree member:type.tree.getMembers()) if(member instanceof MethodTree method) {
                AnnotationTree h=annotation(method.getModifiers(),"ExceptionHandler");
                if(h==null) continue;
                Set<String> names=new LinkedHashSet<>();
                Map<String,ExpressionTree> attrs=arguments(h);
                for(ExpressionTree v:values(attrs.getOrDefault("exception",attrs.get("value")))) {
                    String typeName=className(v);
                    if(typeName!=null) names.add(exceptionKey(typeName,type));
                }
                if(names.isEmpty()) for(VariableTree param:method.getParameters()) {
                    String name=baseType(param.getType());
                    if(name.endsWith("Exception")||name.endsWith("Error")||name.endsWith("Throwable")) names.add(exceptionKey(name,type));
                }
                if(!names.isEmpty()) adviceHandlers.add(new AdviceHandler(type,method,names,local));
            }
        }
    }
    private String exceptionKey(String name,SourceType owner) {
        SourceType target=resolve(name,owner);
        return target!=null?target.qualifiedName:name.contains(".")?name:simple(name);
    }
    private AdviceHandler handler(SourceType owner,String name) {
        String key=exceptionKey(name,owner);
        // Exact source-level matches only. Indirect throws, subtype matching and advice ordering are not inferred.
        List<AdviceHandler> matches=adviceHandlers.stream().filter(h->(!h.local||h.owner.equals(owner))&&h.exceptions.contains(key)).toList();
        List<AdviceHandler> local=matches.stream().filter(AdviceHandler::local).toList();
        if(!local.isEmpty()) matches=local;
        if(matches.size()>1) { warn(owner.qualifiedName+": multiple applicable exception handlers for "+name+"; review advice ordering."); return null; }
        return matches.isEmpty()?null:matches.getFirst();
    }
    private Map<String,Object> annotationSchema(ExpressionTree tree,SourceType owner) {
        if(!(tree instanceof AnnotationTree a)) return null;
        Map<String,ExpressionTree> attrs=arguments(a);
        String implementation=className(attrs.get("implementation"));
        if(implementation!=null&&!Set.of("Void","void").contains(simple(implementation))) {
            ExpressionTree type=((MemberSelectTree)attrs.get("implementation")).getExpression();
            return schema(type,owner);
        }
        String type=literalString(attrs.get("type"),owner,new HashSet<>());
        if(type!=null&&Set.of("object","string","boolean","number","integer").contains(type)) {
            Map<String,Object> result=obj("type",type);
            String format=literalString(attrs.get("format"),owner,new HashSet<>());
            if(format!=null&&!format.isBlank()) result.put("format",format);
            return result;
        }
        return null;
    }
    private static String className(ExpressionTree tree) {
        return tree instanceof MemberSelectTree m&&m.getIdentifier().contentEquals("class")?m.getExpression().toString():null;
    }
    private static List<AnnotationTree> annotationValues(ExpressionTree expr) {
        return values(expr).stream().filter(AnnotationTree.class::isInstance).map(AnnotationTree.class::cast).toList();
    }
    private static List<AnnotationTree> annotations(ModifiersTree mods,String single,String container) {
        List<AnnotationTree> result=new ArrayList<>();
        for(AnnotationTree a:mods.getAnnotations()) {
            String name=simple(a.getAnnotationType().toString());
            if(name.equals(single)) result.add(a);
            else if(name.equals(container)) result.addAll(annotationValues(arguments(a).get("value")));
        }
        return result;
    }
    @SuppressWarnings("unchecked")
    private static Map<String,Object> map(Object value) {
        return value instanceof Map<?,?> m?(Map<String,Object>)m:Map.of();
    }

    private void indexSecurity() {
        for(SourceType owner:types.values()) {
            for(AnnotationTree a:annotations(owner.tree.getModifiers(),"SecurityScheme","SecuritySchemes")) {
                Map<String,ExpressionTree> attrs=arguments(a);
                String name=literalString(attrs.get("name"),owner,new HashSet<>());
                if(name==null||name.isBlank()) { warn(owner.qualifiedName+": unnamed security scheme; skipped."); continue; }
                String kind=attrs.get("type")==null?"":simple(attrs.get("type").toString());
                Map<String,Object> scheme=new LinkedHashMap<>();
                switch(kind) {
                    case "HTTP" -> {
                        String value=literalString(attrs.get("scheme"),owner,new HashSet<>());
                        if(value==null||value.isBlank()) continue;
                        scheme.put("type","http"); scheme.put("scheme",value.toLowerCase(Locale.ROOT));
                        String format=literalString(attrs.get("bearerFormat"),owner,new HashSet<>());
                        if(format!=null&&!format.isBlank()&&value.equalsIgnoreCase("bearer")) scheme.put("bearerFormat",format);
                    }
                    case "APIKEY" -> {
                        String param=literalString(attrs.get("paramName"),owner,new HashSet<>());
                        String in=attrs.get("in")==null?"":simple(attrs.get("in").toString()).toLowerCase(Locale.ROOT);
                        if(param==null||param.isBlank()||!Set.of("header","query","cookie").contains(in)) continue;
                        scheme.putAll(obj("type","apiKey","name",param,"in",in));
                    }
                    case "OPENIDCONNECT" -> {
                        String url=literalString(attrs.get("openIdConnectUrl"),owner,new HashSet<>());
                        if(url==null||url.isBlank()) continue;
                        scheme.putAll(obj("type","openIdConnect","openIdConnectUrl",url));
                    }
                    case "OAUTH2" -> {
                        Map<String,Object> flows=new TreeMap<>();
                        if(attrs.get("flows") instanceof AnnotationTree f) {
                            for(String flow:List.of("implicit","password","clientCredentials","authorizationCode")) {
                                if(!(arguments(f).get(flow) instanceof AnnotationTree declaration)) continue;
                                var fa=arguments(declaration);
                                String auth=literalString(fa.get("authorizationUrl"),owner,new HashSet<>());
                                String token=literalString(fa.get("tokenUrl"),owner,new HashSet<>());
                                String refresh=literalString(fa.get("refreshUrl"),owner,new HashSet<>());
                                if(Set.of("implicit","authorizationCode").contains(flow)&&(auth==null||auth.isBlank())) continue;
                                if(!flow.equals("implicit")&&(token==null||token.isBlank())) continue;
                                Map<String,Object> scopes=new TreeMap<>();
                                for(AnnotationTree scope:annotationValues(fa.get("scopes"))) {
                                    String key=literalString(arguments(scope).get("name"),owner,new HashSet<>());
                                    String desc=literalString(arguments(scope).get("description"),owner,new HashSet<>());
                                    if(key!=null&&!key.isBlank()) scopes.put(key,desc==null?"":desc);
                                }
                                Map<String,Object> data=obj("scopes",scopes);
                                if(auth!=null&&!auth.isBlank()) data.put("authorizationUrl",auth);
                                if(token!=null&&!token.isBlank()) data.put("tokenUrl",token);
                                if(refresh!=null&&!refresh.isBlank()) data.put("refreshUrl",refresh);
                                flows.put(flow,data);
                            }
                        }
                        if(flows.isEmpty()) { warn(owner.qualifiedName+": OAuth2 scheme has no fully specified supported flow; skipped."); continue; }
                        scheme.putAll(obj("type","oauth2","flows",flows));
                    }
                    default -> { warn(owner.qualifiedName+": unsupported @SecurityScheme type "+kind); continue; }
                }
                String desc=literalString(attrs.get("description"),owner,new HashSet<>());
                if(desc!=null&&!desc.isBlank()) scheme.put("description",desc);
                if(securitySchemes.putIfAbsent(name,scheme)!=null) warn("Duplicate security scheme "+name+"; first retained.");
            }
            // Detect configuration signals without assuming their filter-chain scope.
            for(Tree member:owner.tree.getMembers()) if(member instanceof MethodTree m&&simple(baseType(m.getReturnType())).equals("SecurityFilterChain")) {
                Set<String> calls=new HashSet<>();
                new com.sun.source.util.TreeScanner<Void,Void>() {
                    @Override public Void visitMethodInvocation(MethodInvocationTree node,Void unused) {
                        calls.add(simple(node.getMethodSelect().toString()));
                        return super.visitMethodInvocation(node,unused);
                    }
                }.scan(m.getBody(),null);
                if(calls.contains("oauth2ResourceServer")||calls.contains("oauth2Login")||calls.contains("httpBasic")) {
                    String evidence=calls.contains("oauth2ResourceServer")?(calls.contains("jwt")?"JWT resource server":"OAuth2 resource server"):"";
                    if(calls.contains("oauth2Login")) evidence+=(evidence.isEmpty()?"":"; ")+"OAuth2 login";
                    if(calls.contains("httpBasic")) evidence+=(evidence.isEmpty()?"":"; ")+"HTTP Basic";
                    warn(owner.qualifiedName+": detected "+evidence+" configuration; exact endpoint filter-chain requirements not inferred.");
                }
            }
        }
    }
    private List<Map<String,Object>> globalSecurity() {
        List<Map<String,Object>> result=null;
        for(SourceType owner:types.values()) {
            AnnotationTree definition=annotation(owner.tree.getModifiers(),"OpenAPIDefinition");
            if(definition!=null&&arguments(definition).containsKey("security")) {
                if(result==null) result=requirements(annotationValues(arguments(definition).get("security")),owner);
                else warn("Multiple @OpenAPIDefinition security declarations; first retained.");
            }
        }
        return result;
    }
    private List<Map<String,Object>> requirements(List<AnnotationTree> annotations,SourceType owner) {
        List<Map<String,Object>> result=new ArrayList<>();
        for(AnnotationTree a:annotations) {
            String name=literalString(arguments(a).get("name"),owner,new HashSet<>());
            if(name==null||name.isBlank()) continue;
            if(!securitySchemes.containsKey(name)) {
                warn(owner.qualifiedName+": @SecurityRequirement references undefined scheme "+name+"; not guessed."); continue;
            }
            List<String> scopes=new ArrayList<>();
            for(ExpressionTree expr:values(arguments(a).get("scopes"))) {
                String scope=literalString(expr,owner,new HashSet<>()); if(scope!=null) scopes.add(scope);
            }
            if(!Set.of("oauth2","openIdConnect").contains(map(securitySchemes.get(name)).get("type"))&&!scopes.isEmpty()) {
                warn(owner.qualifiedName+": non-OAuth security requirement has scopes; review."); scopes.clear();
            }
            result.add(obj(name,scopes));
        }
        return result;
    }
    private boolean hasRequirements(ModifiersTree mods) { return has(mods,"SecurityRequirement")||has(mods,"SecurityRequirements"); }
    private void applySecurity(Map<String,Object> op,SourceType owner,MethodTree method,AnnotationTree documented) {
        List<AnnotationTree> explicit=null;
        if(arguments(documented).containsKey("security")) explicit=annotationValues(arguments(documented).get("security"));
        else if(hasRequirements(method.getModifiers())) explicit=annotations(method.getModifiers(),"SecurityRequirement","SecurityRequirements");
        else if(hasRequirements(owner.tree.getModifiers())) explicit=annotations(owner.tree.getModifiers(),"SecurityRequirement","SecurityRequirements");
        if(explicit!=null) {
            List<Map<String,Object>> resolved=requirements(explicit,owner);
            // An explicit empty array is a documented no-security override. Unresolved names are NOT such an override.
            if(explicit.isEmpty()||!resolved.isEmpty()) op.put("security",resolved);
        }
        List<Map<String,Object>> evidence=new ArrayList<>();
        for(ModifiersTree mod:List.of(owner.tree.getModifiers(),method.getModifiers())) {
            for(String name:List.of("PreAuthorize","PostAuthorize","Secured","RolesAllowed","PermitAll","DenyAll")) {
                AnnotationTree a=annotation(mod,name);
                if(a==null) continue;
                List<String> literals=new ArrayList<>();
                for(ExpressionTree expr:values(arguments(a).get("value"))) {
                    String value=literalString(expr,owner,new HashSet<>());
                    if(value!=null) literals.add(value);
                }
                evidence.add(obj("annotation",name,"scope",mod==method.getModifiers()?"method":"class","expressions",literals));
            }
        }
        if(!evidence.isEmpty()) {
            op.put("x-security-evidence",evidence);
            if(explicit==null) warn(label(owner,method)+": method/class authorization annotations detected; review runtime auth scheme and method-security enablement.");
        }
    }

    private Map<String,Object> content(List<String> media, String fallback, Map<String,Object> schema) {
        Map<String,Object> result = new TreeMap<>();
        for(String type : media.isEmpty()?List.of(fallback):media) result.put(type,obj("schema",schema));
        return result;
    }

    private Map<String,Object> schema(Tree type, SourceType owner) {
        return schema(type,owner,Map.of(),0);
    }
    private Map<String,Object> schema(Tree type, SourceType owner,Map<String,Map<String,Object>> bindings,int depth) {
        if(depth>32||schemas.size()>=1500) { warn("Schema expansion limit reached; review omitted nested types."); return obj("type","object"); }
        if (type == null) return obj("type","object");
        if (type instanceof AnnotatedTypeTree a) {
            Map<String,Object> r=schema(a.getUnderlyingType(),owner,bindings,depth+1);
            applyValidation(r,a.getAnnotations(),owner); return r;
        }
        if (type instanceof ArrayTypeTree a) {
            if (a.getType().toString().equals("byte")) return obj("type","string","format","byte");
            return obj("type","array","items",schema(a.getType(),owner,bindings,depth+1));
        }
        if (type instanceof WildcardTree w) return w.getBound()==null||w.getKind()==Tree.Kind.SUPER_WILDCARD?obj("type","object"):schema(w.getBound(),owner,bindings,depth+1);
        if(bindings.containsKey(type.toString())) return new LinkedHashMap<>(bindings.get(type.toString()));
        String name = simple(baseType(type));
        List<? extends Tree> args = type instanceof ParameterizedTypeTree p ? p.getTypeArguments() : List.of();
        if (Set.of("ResponseEntity","HttpEntity","Optional","CompletableFuture","CompletionStage","Mono","Callable","DeferredResult","WebAsyncTask").contains(name))
            return args.isEmpty()?obj("type","object"):schema(args.getFirst(),owner,bindings,depth+1);
        if (Set.of("List","Collection","Iterable","ArrayList","LinkedList","Flux","Set","HashSet","SortedSet","LinkedHashSet").contains(name)) {
            Map<String,Object> r = obj("type","array","items",args.isEmpty()?obj("type","object"):schema(args.getFirst(),owner,bindings,depth+1));
            if(name.endsWith("Set")) r.put("uniqueItems",true);
            return r;
        }
        if (Set.of("Map","HashMap","LinkedHashMap","TreeMap","SortedMap").contains(name))
            return obj("type","object","additionalProperties",args.size()==2?schema(args.get(1),owner,bindings,depth+1):true);
        if (Set.of("Page","Slice").contains(name)) {
            warn("Page/Slice response is approximated; review Spring Data serialization format.");
            return obj("type","object","properties",obj("content",obj("type","array","items",args.isEmpty()?obj("type","object"):schema(args.getFirst(),owner,bindings,depth+1)),
                    "number",obj("type","integer","format","int32"),"size",obj("type","integer","format","int32"),
                    "totalElements",obj("type","integer","format","int64"),"totalPages",obj("type","integer","format","int32")));
        }
        Map<String,Object> scalar = switch(name) {
            case "void","Void" -> obj("x-no-body",true);
            case "String","char","Character","CharSequence" -> obj("type","string");
            case "UUID" -> obj("type","string","format","uuid");
            case "byte","Byte","short","Short","int","Integer","AtomicInteger" -> obj("type","integer","format","int32");
            case "long","Long","AtomicLong" -> obj("type","integer","format","int64");
            case "BigInteger" -> obj("type","integer");
            case "float","Float" -> obj("type","number","format","float");
            case "double","Double" -> obj("type","number","format","double");
            case "BigDecimal","Number" -> obj("type","number");
            case "boolean","Boolean" -> obj("type","boolean");
            case "LocalDate" -> obj("type","string","format","date");
            case "Instant","LocalDateTime","ZonedDateTime","OffsetDateTime","Date","Timestamp" -> obj("type","string","format","date-time");
            case "LocalTime","Duration","Period","URI","URL","ObjectId" -> obj("type","string");
            case "MultipartFile","Resource","InputStream" -> obj("type","string","format","binary");
            case "Object","JsonNode","JSONObject" -> obj("type","object");
            default -> null;
        };
        if (scalar != null) return scalar;
        SourceType target = resolve(baseType(type),owner);
        if (target == null) {
            warn(owner.qualifiedName+": unresolved type "+type+" represented as an object.");
            return obj("type","object");
        }
        Map<String,Map<String,Object>> targetBindings=bind(target,args,owner,bindings,depth+1);
        String key=componentName(target);
        if(!targetBindings.isEmpty()) key+="__"+bindingKey(targetBindings);
        if(!args.isEmpty()&&targetBindings.isEmpty()) warn("Generic parameters unresolved for "+type+"; review.");
        if (!schemas.containsKey(key)) {
            schemas.put(key,obj("type","object")); // break recursive cycles
            Map<String,Object> component;
            if (target.tree.getKind()==Tree.Kind.ENUM) {
                List<String> constants = new ArrayList<>();
                for(Tree member:target.tree.getMembers()) if (member instanceof VariableTree field
                        && field.getInitializer() instanceof NewClassTree
                        && field.getType()!=null && field.getType().toString().equals(target.tree.getSimpleName().toString()))
                    constants.add(field.getName().toString());
                component = obj("type","string");
                if (!constants.isEmpty()) component.put("enum",constants);
            } else {
                Map<String,Object> props = new TreeMap<>();
                Set<String> required = new TreeSet<>();
                addFields(target,props,required,new HashSet<>(),targetBindings,depth+1);
                component = obj("type","object","properties",props);
                if(!required.isEmpty()) component.put("required",new ArrayList<>(required));
            }
            schemas.put(key,component);
        }
        return obj("$ref","#/components/schemas/"+key);
    }

    private Map<String,Map<String,Object>> bind(SourceType target,List<? extends Tree> args,SourceType owner,Map<String,Map<String,Object>> inherited,int depth) {
        if(depth>32) return Map.of();
        Map<String,Map<String,Object>> result=new TreeMap<>();
        for(int i=0;i<target.tree.getTypeParameters().size();i++) {
            TypeParameterTree variable=target.tree.getTypeParameters().get(i);
            Map<String,Object> value=i<args.size()?schema(args.get(i),owner,inherited,depth+1):obj("type","object");
            result.put(variable.getName().toString(),value);
        }
        return result;
    }
    private static String bindingKey(Map<String,Map<String,Object>> bindings) {
        try {
            return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(bindings.toString().getBytes(StandardCharsets.UTF_8))).substring(0,16);
        } catch(java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private void addFields(SourceType type,Map<String,Object> props,Set<String> required,Set<String> seen,Map<String,Map<String,Object>> bindings,int depth) {
        if(depth>32||!seen.add(type.qualifiedName)) return;
        Tree parent = type.tree.getExtendsClause();
        if (parent != null) {
            SourceType inherited = resolve(baseType(parent),type);
            if (inherited != null) {
                List<? extends Tree> args=parent instanceof ParameterizedTypeTree pt?pt.getTypeArguments():List.of();
                addFields(inherited,props,required,seen,bind(inherited,args,type,bindings,depth+1),depth+1);
            }
            else if (!parent.toString().equals("Object")) warn("Unresolved DTO superclass "+parent+" in "+type.qualifiedName);
        }
        Set<String> ignored=new HashSet<>();
        AnnotationTree ignoreProps=annotation(type.tree.getModifiers(),"JsonIgnoreProperties");
        if(ignoreProps!=null) for(ExpressionTree expr:values(arguments(ignoreProps).get("value"))) {
            String value=literalString(expr,type,new HashSet<>()); if(value!=null) ignored.add(value);
        }
        ignored.forEach(name->{props.remove(name);required.remove(name);});
        for(Tree member:type.tree.getMembers()) {
            if(!(member instanceof VariableTree field) || field.getType()==null) continue;
            Set<Modifier> flags = field.getModifiers().getFlags();
            AnnotationTree ignore=annotation(field.getModifiers(),"JsonIgnore");
            if(flags.contains(Modifier.STATIC)||flags.contains(Modifier.TRANSIENT)||(ignore!=null&&boolArg(ignore,"value",true))) continue;
            if (has(field.getModifiers(),"JsonUnwrapped") || has(field.getModifiers(),"JsonAnyGetter"))
                warn(type.qualifiedName+": Jackson flattening/dynamic properties require review.");
            String fieldName = field.getName().toString();
            AnnotationTree property = annotation(field.getModifiers(),"JsonProperty");
            if (property!=null) {
                String explicit = literalString(arguments(property).get("value"),type,new HashSet<>());
                if(explicit!=null && !explicit.isBlank()) fieldName=explicit;
            }
            if(ignored.contains(fieldName)) {props.remove(fieldName);required.remove(fieldName);continue;}
            Map<String,Object> s = schema(field.getType(),type,bindings,depth+1);
            applyValidation(s,field.getModifiers(),type);
            if (property!=null) {
                ExpressionTree access = arguments(property).get("access");
                if (access!=null) {
                    if(simple(access.toString()).equals("READ_ONLY")) putConstraint(s,"readOnly",true);
                    if(simple(access.toString()).equals("WRITE_ONLY")) putConstraint(s,"writeOnly",true);
                }
            }
            AnnotationTree documentation=annotation(field.getModifiers(),"Schema");
            if(documentation!=null) {
                String desc=literalString(arguments(documentation).get("description"),type,new HashSet<>());
                if(desc!=null&&!desc.isBlank()) putConstraint(s,"description",desc);
            }
            props.put(fieldName,s);
            required.remove(fieldName);
            if (has(field.getModifiers(),"NotNull") || has(field.getModifiers(),"NotBlank") || has(field.getModifiers(),"NotEmpty")
                    || (property!=null && boolArg(property,"required",false))) required.add(fieldName);
        }
    }

    // Reference Object cannot carry schema metadata siblings in OpenAPI 3.0.
    private void putConstraint(Map<String,Object> schema,String key,Object value) {
        if(schema.containsKey("$ref")) {
            Object ref=schema.remove("$ref");
            schema.put("allOf",List.of(obj("$ref",ref)));
        }
        schema.put(key,value);
    }

    private void applyValidation(Map<String,Object> schema, ModifiersTree mods, SourceType owner) {
        applyValidation(schema,mods.getAnnotations(),owner);
    }

    private void applyValidation(Map<String,Object> schema,List<? extends AnnotationTree> annotations,SourceType owner) {
        for(AnnotationTree a:annotations) {
            Map<String,ExpressionTree> attrs=arguments(a);
            String name=simple(a.getAnnotationType().toString());
            String category=Objects.toString(schema.get("type"),"");
            switch(name) {
                case "Size" -> {
                    String minKey=category.equals("array")?"minItems":category.equals("object")?"minProperties":category.equals("string")?"minLength":null;
                    String maxKey=category.equals("array")?"maxItems":category.equals("object")?"maxProperties":category.equals("string")?"maxLength":null;
                    if(minKey!=null) {
                        Number min=number(attrs.get("min")), max=number(attrs.get("max"));
                        if(min!=null) putConstraint(schema,minKey,min);
                        if(max!=null) putConstraint(schema,maxKey,max);
                    }
                }
                case "NotBlank","NotEmpty" -> {
                    String key=category.equals("array")?"minItems":category.equals("object")?"minProperties":category.equals("string")?"minLength":null;
                    if(key!=null) putConstraint(schema,key,Math.max(1,schema.get(key) instanceof Number n?n.intValue():0));
                }
                case "Min","Max" -> {
                    Number n=number(attrs.get("value"));
                    if(n!=null && Set.of("integer","number").contains(category)) putConstraint(schema,name.equals("Min")?"minimum":"maximum",n);
                }
                case "DecimalMin","DecimalMax" -> {
                    String raw=literalString(attrs.get("value"),owner,new HashSet<>());
                    if(raw!=null&&Set.of("integer","number").contains(category)) try {
                        boolean min=name.equals("DecimalMin");
                        putConstraint(schema,min?"minimum":"maximum",new java.math.BigDecimal(raw));
                        if(!boolArg(a,"inclusive",true)) putConstraint(schema,min?"exclusiveMinimum":"exclusiveMaximum",true);
                    } catch(NumberFormatException e) { warn(owner.qualifiedName+": invalid decimal constraint."); }
                }
                case "Pattern" -> {
                    String p=literalString(attrs.get("regexp"),owner,new HashSet<>());
                    if(p!=null && category.equals("string")) putConstraint(schema,"pattern",p);
                }
                case "Email" -> { if(category.equals("string")) putConstraint(schema,"format","email"); }
                case "Positive","PositiveOrZero","Negative","NegativeOrZero" -> {
                    if(Set.of("integer","number").contains(category)) {
                        boolean positive=name.startsWith("Positive");
                        putConstraint(schema,positive?"minimum":"maximum",0);
                        if(!name.endsWith("OrZero")) putConstraint(schema,positive?"exclusiveMinimum":"exclusiveMaximum",true);
                    }
                }
                default -> { }
            }
        }
    }

    private SourceType resolve(String name,SourceType owner) {
        if(types.containsKey(name)) return types.get(name);
        String nested=owner.qualifiedName+"."+name;
        if(types.containsKey(nested)) return types.get(nested);
        String pkg=owner.unit.getPackageName()==null?"":owner.unit.getPackageName().toString()+".";
        if(types.containsKey(pkg+name)) return types.get(pkg+name);
        for(ImportTree imp:owner.unit.getImports()) {
            String imported=imp.getQualifiedIdentifier().toString();
            if(imported.endsWith(".*")) {
                SourceType t=types.get(imported.substring(0,imported.length()-1)+name);
                if(t!=null) return t;
            } else if(simple(imported).equals(simple(name)) && types.containsKey(imported)) return types.get(imported);
        }
        List<SourceType> matches=bySimpleName.getOrDefault(simple(name),List.of());
        return matches.size()==1?matches.getFirst():null;
    }

    private String componentName(SourceType type) {
        String name=type.tree.getSimpleName().toString();
        return bySimpleName.getOrDefault(name,List.of()).size()==1?name:type.qualifiedName;
    }

    private String joinPath(String prefix,String suffix) {
        String combined=("/"+prefix+"/"+suffix).replaceAll("/{2,}","/");
        if(combined.length()>1 && combined.endsWith("/")) combined=combined.substring(0,combined.length()-1);
        if(combined.contains("$"+"{") || combined.contains("*") && !combined.contains("{") || combined.contains("?")) return null;
        Matcher matcher=PATH_VAR.matcher(combined);
        String normalized=matcher.replaceAll("{$1}");
        String remaining=PATH_VAR.matcher(normalized).replaceAll("");
        if(remaining.contains("{") || remaining.contains("}")) return null;
        return normalized;
    }

    private static boolean isVoid(Tree type) {
        if(type==null) return true;
        if(Set.of("void","Void").contains(simple(baseType(type)))) return true;
        if(type instanceof ParameterizedTypeTree p && Set.of("ResponseEntity","HttpEntity","Mono","CompletableFuture").contains(simple(baseType(type)))
                && p.getTypeArguments().size()==1) return isVoid(p.getTypeArguments().getFirst());
        return false;
    }

    private static String baseType(Tree type) {
        if(type==null) return "";
        if(type instanceof ParameterizedTypeTree p) return baseType(p.getType());
        if(type instanceof AnnotatedTypeTree a) return baseType(a.getUnderlyingType());
        return type.toString();
    }
    private static String simple(String s) { return s.substring(s.lastIndexOf('.')+1); }
    private static AnnotationTree annotation(ModifiersTree mods,String name) {
        return mods.getAnnotations().stream().filter(a->simple(a.getAnnotationType().toString()).equals(name)).findFirst().orElse(null);
    }
    private static boolean has(ModifiersTree mods,String name) { return annotation(mods,name)!=null; }
    private static Map<String,ExpressionTree> arguments(AnnotationTree a) {
        Map<String,ExpressionTree> result=new HashMap<>();
        if(a!=null) for(ExpressionTree e:a.getArguments()) {
            if(e instanceof AssignmentTree assignment) result.put(assignment.getVariable().toString(),assignment.getExpression());
            else result.put("value",e);
        }
        return result;
    }
    private static boolean boolArg(AnnotationTree a,String key,boolean fallback) {
        ExpressionTree e=arguments(a).get(key);
        return e instanceof LiteralTree l && l.getValue() instanceof Boolean b?b:fallback;
    }
    private static List<? extends ExpressionTree> values(ExpressionTree expr) {
        if(expr==null) return List.of();
        if(expr instanceof NewArrayTree array) return array.getInitializers()==null?List.of():array.getInitializers();
        return List.of(expr);
    }
    private List<String> strings(ExpressionTree expr,SourceType owner) {
        List<String> result=new ArrayList<>();
        for(ExpressionTree e:values(expr)) {
            String s=literalString(e,owner,new HashSet<>());
            if(s==null) warn(owner.qualifiedName+": unsupported path expression "+e);
            else result.add(s);
        }
        return result;
    }
    private String literalString(ExpressionTree e,SourceType owner,Set<String> seen) {
        if(e==null) return null;
        if(e instanceof LiteralTree l && l.getValue() instanceof String s) return s;
        if(e instanceof ParenthesizedTree p) return literalString(p.getExpression(),owner,seen);
        if(e instanceof BinaryTree b && e.getKind()==Tree.Kind.PLUS) {
            String a=literalString(b.getLeftOperand(),owner,new HashSet<>(seen)),
                    c=literalString(b.getRightOperand(),owner,new HashSet<>(seen));
            return a==null||c==null?null:a+c;
        }
        if(e instanceof IdentifierTree || e instanceof MemberSelectTree) {
            String name=simple(e.toString());
            SourceType target=owner;
            if(e instanceof MemberSelectTree m) {
                target=resolve(m.getExpression().toString(),owner);
                if(target==null) return null;
            }
            if(!seen.add(target.qualifiedName+"#"+name)) return null;
            for(Tree member:target.tree.getMembers()) if(member instanceof VariableTree f
                    && f.getName().contentEquals(name)
                    && f.getModifiers().getFlags().contains(Modifier.STATIC)
                    && f.getModifiers().getFlags().contains(Modifier.FINAL))
                return literalString(f.getInitializer(),target,seen);
        }
        return null;
    }
    private static Number number(ExpressionTree e) {
        if(e instanceof LiteralTree l && l.getValue() instanceof Number n) return n;
        if(e instanceof UnaryTree u && e.getKind()==Tree.Kind.UNARY_MINUS) {
            Number n=number(u.getExpression());
            if(n!=null) return -n.doubleValue();
        }
        return null;
    }
    private static Object typedDefault(String value, Map<String,Object> s) {
        try {
            return switch(Objects.toString(s.get("type"),"")) {
                case "integer" -> Long.valueOf(value);
                case "number" -> new java.math.BigDecimal(value);
                case "boolean" -> value.equalsIgnoreCase("true")?true:value.equalsIgnoreCase("false")?false:MISSING;
                case "string" -> value;
                default -> MISSING;
            };
        } catch(NumberFormatException e) { return MISSING; }
    }
    private static String label(SourceType type,MethodTree m) { return type.qualifiedName+"#"+m.getName(); }
    private void warn(String warning) { if(warnings.size()<MAX_WARNINGS) warnings.add(warning); }
    public static Map<String,Object> obj(Object... entries) {
        Map<String,Object> map=new LinkedHashMap<>();
        for(int i=0;i<entries.length;i+=2) map.put((String)entries[i],entries[i+1]);
        return map;
    }
}
