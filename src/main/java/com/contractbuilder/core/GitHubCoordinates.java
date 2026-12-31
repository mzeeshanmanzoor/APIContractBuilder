package com.contractbuilder.core;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

/** GitHub.com-only coordinates. No arbitrary URLs, clone commands or filesystem interpolation. */
public record GitHubCoordinates(String repository,String branch,String modulePath) {
    private static final Pattern OWNER=Pattern.compile("[A-Za-z0-9][A-Za-z0-9-]{0,38}");
    private static final Pattern REPO=Pattern.compile("[A-Za-z0-9._-]{1,100}");
    private static final Pattern SHA=Pattern.compile("[a-fA-F0-9]{40}|[a-fA-F0-9]{64}");
    private static final Pattern INVALID_BRANCH=Pattern.compile("[\\p{Cntrl}\\s~^:?*\\[\\\\]");
    public GitHubCoordinates {
        repository=normalizeRepository(repository);
        branch=normalizeBranch(branch);
        modulePath=normalizeModule(modulePath);
    }
    public static String normalizeRepository(String raw) {
        if(raw==null||raw.isBlank()||raw.length()>500) throw new IllegalArgumentException("Enter a GitHub owner/repository or https://github.com/owner/repository.");
        String value=raw.strip();
        if(value.startsWith("https://")) {
            URI uri;
            try {uri=URI.create(value);} catch(IllegalArgumentException e) {throw new IllegalArgumentException("Invalid GitHub repository URL.");}
            if(!"github.com".equalsIgnoreCase(uri.getHost())||uri.getUserInfo()!=null||uri.getPort()!=-1||
                    uri.getRawQuery()!=null||uri.getRawFragment()!=null) throw new IllegalArgumentException("Only github.com repository URLs without credentials or extra parameters are supported.");
            value=uri.getRawPath();
            if(value==null||!value.startsWith("/")) throw new IllegalArgumentException("Enter a GitHub repository URL.");
            value=value.substring(1);
        }
        if(value.endsWith("/")) value=value.substring(0,value.length()-1);
        if(value.toLowerCase(Locale.ROOT).endsWith(".git")) value=value.substring(0,value.length()-4);
        String[] parts=value.split("/",-1);
        if(parts.length!=2||!OWNER.matcher(parts[0]).matches()||!REPO.matcher(parts[1]).matches()||
                parts[1].equals(".")||parts[1].equals("..")) throw new IllegalArgumentException("Use owner/repository or the GitHub repository home URL, not a branch, file, SSH URL or arbitrary host.");
        return value.toLowerCase(Locale.ROOT);
    }
    public static String normalizeBranch(String raw) {
        if(raw==null||raw.isBlank()) return "";
        String value=raw.strip();
        if(value.length()>250||value.equals("@")||value.startsWith("-")||value.contains("..")||value.contains("@{")||
                value.endsWith(".")||INVALID_BRANCH.matcher(value).find()) throw new IllegalArgumentException("Invalid GitHub branch name.");
        for(String part:value.split("/",-1)) if(part.isEmpty()||part.startsWith(".")||part.endsWith(".lock"))
            throw new IllegalArgumentException("Invalid GitHub branch name.");
        return value;
    }
    public static String normalizeModule(String raw) {
        if(raw==null||raw.isBlank()||raw.strip().equals(".")) return "";
        String value=raw.strip();
        if(value.length()>500||value.startsWith("/")||value.indexOf('\\')>=0) throw new IllegalArgumentException("Repository subdirectory must be a forward-slash relative path.");
        if(value.endsWith("/")) value=value.substring(0,value.length()-1);
        for(String part:value.split("/",-1)) if(!safeSegment(part)) throw new IllegalArgumentException("Invalid repository subdirectory.");
        return value;
    }
    static boolean safeSegment(String part) {
        if(part.isEmpty()||part.equals(".")||part.equals("..")||part.endsWith(".")||part.endsWith(" ")||
                part.chars().anyMatch(c->c<32||c==127||"\\:<>\"|?*".indexOf(c)>=0)) return false;
        String first=part.split("\\.",2)[0].toUpperCase(Locale.ROOT);
        return !first.matches("CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]");
    }
    public static String requireSha(String sha) {
        if(sha==null||!SHA.matcher(sha).matches()) throw new IllegalArgumentException("GitHub returned an invalid commit identifier.");
        return sha.toLowerCase(Locale.ROOT);
    }
    public String identity() {
        if(branch.isEmpty()) throw new IllegalStateException("Resolve the default branch before deriving repository identity.");
        return "GITHUB\u0000"+repository+"\u0000"+branch+"\u0000"+modulePath;
    }
    public String url() {return "https://github.com/"+repository;}
    public String display() {return url()+" @ "+branch+(modulePath.isEmpty()?"":" / "+modulePath);}
    public URI repositoryApi() {return URI.create("https://api.github.com/repos/"+repository);}
    public URI branchesApi() {return URI.create(repositoryApi()+"/branches?per_page=100&page=1");}
    public URI branchApi() {
        if(branch.isEmpty()) throw new IllegalStateException("Branch must be resolved.");
        return URI.create(repositoryApi()+"/branches/"+segment(branch));
    }
    public URI archiveApi(String sha) {return URI.create(repositoryApi()+"/zipball/"+requireSha(sha));}
    private static String segment(String raw) {return URLEncoder.encode(raw,StandardCharsets.UTF_8).replace("+","%20");}
    /** Only GitHub's archive service is allowed as the single follow-up download host. */
    public static URI checkedArchiveRedirect(String location) {
        URI uri;
        try {uri=URI.create(location);} catch(RuntimeException e) {throw new IllegalArgumentException("GitHub returned an invalid archive redirect.");}
        if(!"https".equalsIgnoreCase(uri.getScheme())||!"codeload.github.com".equalsIgnoreCase(uri.getHost())||
                uri.getUserInfo()!=null||(uri.getPort()!=-1&&uri.getPort()!=443)||uri.getFragment()!=null||
                uri.getRawPath()==null||!uri.getRawPath().startsWith("/")) throw new IllegalArgumentException("Unexpected GitHub archive download host; download blocked.");
        return uri;
    }
}
