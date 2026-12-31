"use strict";
const $ = id => document.getElementById(id);
const el = (tag, text, className) => {
  const node = document.createElement(tag);
  if (text !== undefined) node.textContent = text;
  if (className) node.className = className;
  return node;
};
let projects = [], selectedId = null, selectedRevision = null, currentSpec = null, settings = {}, busy = false;
let sourceType = "LOCAL", branchLoading=false, branchSequence=0, browseLoading=false, reviewSequence=0;
const sourceRadios=[...document.querySelectorAll('input[name="source-type"]')];
function setSource(kind) {
  sourceType=kind;
  sourceRadios.forEach(input=>input.checked=input.value===kind);
  $("local-source").hidden=kind!=="LOCAL";$("github-source").hidden=kind!=="GITHUB";
  $("path").disabled=kind!=="LOCAL";$("path").required=kind==="LOCAL";
  ["repo","branch","module-path"].forEach(id=>$(id).disabled=kind!=="GITHUB");
  $("repo").required=kind==="GITHUB";
  $("browse-folder").disabled=kind!=="LOCAL"||busy||browseLoading||settings.localBrowseEnabled===false;
  $("load-branches").disabled=kind!=="GITHUB"||busy||branchLoading;
  $("watch").parentElement.lastChild.textContent=kind==="GITHUB"?" Automatically check the selected branch for changes":" Automatically scan for changes";
  status("scan-status","");
}
sourceRadios.forEach(input=>input.addEventListener("change",()=>{if(input.checked)setSource(input.value);}));
function shortCommit(sha){return sha?sha.slice(0,10):"—";}
function commitLink(repo,sha) {
  if(!/^[a-z0-9][a-z0-9-]{0,38}\/[a-z0-9._-]{1,100}$/.test(repo||"")||!/^[a-f0-9]{40}$|^[a-f0-9]{64}$/.test(sha||""))return null;
  const link=el("a",shortCommit(sha));
  link.href="https://github.com/"+repo+"/commit/"+sha;
  link.target="_blank";link.rel="noopener noreferrer";link.title=sha;return link;
}
$("repo").addEventListener("input",()=>{
  branchSequence++;$("branch-options").replaceChildren();$("branch").value="";
  $("branch-hint").textContent="Select a loaded branch or enter its exact name.";status("github-status","");
});
$("load-branches").addEventListener("click",async()=>{
  if(busy||branchLoading||sourceType!=="GITHUB")return;
  const repo=$("repo").value.trim();
  if(!repo){status("github-status","Enter a repository first.","error");return;}
  const sequence=++branchSequence;branchLoading=true;$("load-branches").disabled=true;
  status("github-status","Loading repository branches…");
  try {
    const result=await api("/api/github/repository",{repository:repo});
    if(sequence!==branchSequence||sourceType!=="GITHUB")return;
    $("branch-options").replaceChildren();
    for(const name of result.branches){const option=el("option");option.value=name;$("branch-options").append(option);}
    if(!$("branch").value)$("branch").value=result.defaultBranch;
    $("branch-hint").textContent="Default: "+result.defaultBranch+(result.moreBranchesMayExist?". More branches may exist — type a branch name manually.":". Select a suggestion or type a branch name.");
    status("github-status",(result.privateRepository?"Private repository":"Public repository")+" · "+result.branches.length+" branch option(s) loaded.","success");
  }catch(e){if(sequence===branchSequence)status("github-status",e.message,"error");}
  finally{branchLoading=false;$("load-branches").disabled=busy||sourceType!=="GITHUB";}
});
async function api(path, body, method = "POST") {
  const options = body === undefined ? {} : {method, headers:{"Content-Type":"application/json"}, body:JSON.stringify(body)};
  const response = await fetch(path, options);
  if (!response.ok) {
    const message = await response.json().catch(() => ({}));
    throw new Error(message.error || "Request failed (" + response.status + ")");
  }
  return response.json();
}
function status(id,message,type) {
  const node = $(id); node.textContent = message || "";
  node.className = message ? "status" + (type ? " " + type : "") : "";
}
function setBusy(value) {
  busy = value; ["scan-button","rescan","toggle-watch","refresh"].forEach(id => $(id).disabled = value);
  sourceRadios.forEach(input=>input.disabled=value||(input.value==="GITHUB"&&settings.githubEnabled===false));
  $("browse-folder").disabled=value||browseLoading||sourceType!=="LOCAL"||settings.localBrowseEnabled===false;
  $("load-branches").disabled=value||branchLoading||sourceType!=="GITHUB";
  $("scan-button").textContent = value ? "Working…" : "Generate contract";
  aiButtonState();
}
function date(value) { return value ? new Date(value).toLocaleString() : "Not scanned"; }
function projectApi(suffix = "") { return "/api/projects/" + encodeURIComponent(selectedId) + suffix; }
function showTab(id) {
  document.querySelectorAll("[data-tab]").forEach(b => b.setAttribute("aria-selected",String(b.dataset.tab === id)));
  ["operations","changes","warnings","quality","ai-review"].forEach(t => $(t).hidden = t !== id);
}
document.querySelectorAll("[data-tab]").forEach(b => b.addEventListener("click",() => showTab(b.dataset.tab)));
function renderProjects() {
  const root = $("projects"); root.replaceChildren();
  if (!projects.length) root.append(el("p","No projects yet. Generate your first contract.","hint"));
  for (const p of projects) {
    const btn = el("button",undefined,"project" + (p.id === selectedId ? " selected" : ""));
    btn.type = "button"; btn.disabled = busy;
    const remote=p.sourceType==="GITHUB";
    const subtitle=remote?"GitHub · "+p.repository+" @ "+p.branch+(p.modulePath?" / "+p.modulePath:""):"Local · "+p.path;
    btn.append(el("span",p.title,"project-name"),el("span",subtitle,"project-meta"),
      el("span",(p.watch ? "Watching · " : "") + date(p.lastScannedAt)+(remote&&p.lastCommitSha?" · "+shortCommit(p.lastCommitSha):""),"project-meta"));
    if (p.lastError) btn.append(el("span","Last scan failed: " + p.lastError,"project-meta"));
    btn.addEventListener("click",() => selectProject(p.id).catch(e => status("scan-status",e.message,"error")));
    root.append(btn);
  }
}
async function refresh() {
  projects = await api("/api/projects"); renderProjects();
}
function renderDiff(report, target="diff-list") {
  $(target).replaceChildren();
  if (!report.changes.length) {$(target).append(el("p","No classified changes to report.","hint")); return;}
  for (const c of report.changes) {
    const row = el("div",undefined,"change"), message=el("div");
    row.append(el("span",c.severity.replace("_"," "),"severity "+c.severity));
    message.append(el("strong",c.location,"route"),el("p",c.message));
    row.append(message); $(target).append(row);
  }
}
function renderOperations(spec) {
  const root = $("operations"); root.replaceChildren();
  let count = 0;
  for (const [path,item] of Object.entries(spec.paths || {})) {
    for (const [method,op] of Object.entries(item)) {
      if (!["get","post","put","patch","delete","head","options","trace"].includes(method)) continue;
      const row=el("div",undefined,"operation"), content=el("div");
      row.append(el("span",method.toUpperCase(),"verb "+method));
      content.append(el("div",path,"route"),el("div",op.summary || "","op-summary"));
      const evidence=(op["x-security-evidence"]||[]).map(v=>v.annotation).join(", ");
      const security=op.security===undefined?"":op.security.length?"Security: "+op.security.map(v=>Object.keys(v).join(", ")).join(" / "):"Documented public override";
      if(evidence||security) content.append(el("div",[security,evidence&&"Annotations: "+evidence].filter(Boolean).join(" · "),"op-summary"));
      row.append(content);
      row.append(el("span",Object.keys(op.responses||{}).join(", "),"response-codes"));
      root.append(row); count++;
    }
  }
  if (!count) root.append(el("p","No supported operations found. Check the scan warnings.","hint"));
}
async function selectRevision(revision) {
  const id = selectedId, rev = Number(revision);
  const [detail,spec,quality] = await Promise.all([api(projectApi("/versions/"+rev)),api(projectApi("/versions/"+rev+"/openapi.json")),api(projectApi("/versions/"+rev+"/validation"))]);
  if (id !== selectedId || Number($("history").value) !== rev) return;
  selectedRevision = rev; currentSpec = spec;
  aiButtonState();
  reviewSequence++; $("review-result").replaceChildren(); status("review-status",""); $("review-generate").disabled=false;
  $("endpoint-count").textContent=detail.endpointCount;
  $("revision").textContent=detail.revision;
  $("breaking").textContent=detail.diff.breaking;
  $("review").textContent=detail.diff.review;
  $("snapshot-meta").textContent="Saved "+date(detail.createdAt)+" · AI: "+detail.aiStatus.replaceAll("_"," ").toLowerCase();
  $("revision-source").replaceChildren();
  if(detail.sourceType==="GITHUB") {
    $("revision-source").append(document.createTextNode("Revision source: "+detail.repository+" @ "+detail.branch+" · commit "));
    const link=commitLink(detail.repository,detail.commitSha);
    $("revision-source").append(link||document.createTextNode(shortCommit(detail.commitSha)));
    if(detail.modulePath)$("revision-source").append(document.createTextNode(" · "+detail.modulePath));
  }else $("revision-source").textContent="Revision source: local directory";
  $("openapi").href=detail.openApiUrl; $("swagger").href=detail.swaggerUrl; $("yaml").href=projectApi("/versions/"+rev+"/openapi.yaml");
  $("to").value=rev; const prior=[...$("from").options].find(o=>Number(o.value)<rev);
  if (prior) $("from").value=prior.value;
  renderOperations(spec); renderDiff(detail.diff);
  renderQuality(quality,"validation-summary","validation-issues","Saved draft");
  ["baseline-status","baseline-issues","baseline-diff"].forEach(id=>$(id).replaceChildren());
  $("baseline-file").value="";$("runtime-file").value="";$("runtime-results").replaceChildren();status("runtime-status","");
  if(!quality.valid) status("project-status","This draft has contract validation errors. Review before exporting.","error");
  $("warnings").replaceChildren();
  if (!detail.warnings.length) $("warnings").append(el("p","No scan warnings recorded.","hint"));
  for (const warning of detail.warnings) $("warnings").append(el("div",warning,"warning"));
}
async function selectProject(id, preferredRevision) {
  selectedId=id;
  const p=projects.find(item=>item.id===id);
  if(!p) return;
  renderProjects(); $("detail").hidden=false;
  $("project-title").textContent=p.title; $("project-path").textContent=p.path;
  $("project-source").replaceChildren();
  if(p.sourceType==="GITHUB"){
    $("project-source").append(document.createTextNode("GitHub · "+p.branch+(p.modulePath?" / "+p.modulePath:"")+" · last checked commit: "));
    const link=commitLink(p.repository,p.lastCommitSha);
    $("project-source").append(link||document.createTextNode(shortCommit(p.lastCommitSha)));
    if(p.watch)$("project-source").append(document.createTextNode(" · checks at least "+(settings.githubWatchMinutes||5)+" min apart"));
  }else $("project-source").textContent="Local directory";
  $("toggle-watch").textContent=p.watch?"Stop watching":"Enable watch";
  status("project-status",p.lastError?"Last scan failed: "+p.lastError:"",p.lastError?"error":"");
  const history=await api(projectApi("/versions"));
  if(id!==selectedId) return;
  ["history","from","to"].forEach(name=>{
    const control=$(name); control.replaceChildren();
    for (const item of history) {
      const option=el("option",name==="history"?"Revision "+item.revision+" · "+date(item.createdAt)+(item.commitSha?" · "+shortCommit(item.commitSha):""):"Revision "+item.revision);
      option.value=item.revision; control.append(option);
    }
  });
  if(!history.length) return;
  $("history").value=preferredRevision||history[0].revision;
  await selectRevision($("history").value);
}
$("history").addEventListener("change",()=>selectRevision($("history").value).catch(e=>status("project-status",e.message,"error")));
$("sample").addEventListener("click",()=>{
  setSource("LOCAL");$("path").value="examples/sample-service"; $("title").value="Customer Service API"; $("version").value="1.0.0"; $("server").value="http://localhost:8080";
});
$("advanced-sample").addEventListener("click",()=>{
  setSource("LOCAL");$("path").value="examples/advanced-service"; $("title").value="Order API"; $("version").value="1.0.0"; $("server").value="http://localhost:8080";
});
function renderQuality(report,summaryId,issuesId,label) {
  status(summaryId,label+": "+report.errors+" error(s), "+report.warnings+" warning(s). "+
    (report.valid?"Passed supported offline checks. Runtime review still required.":"Resolve errors before publishing."),report.valid?"success":"error");
  const container=$(issuesId);container.replaceChildren();
  for(const issue of report.issues) {
    const row=el("div",undefined,"warning");
    row.append(el("strong",issue.severity+" · "+issue.location),el("div",issue.message));
    container.append(row);
  }
}
$("baseline-form").addEventListener("submit",async e=>{
  e.preventDefault(); if(!selectedId||!selectedRevision)return;
  const file=$("baseline-file").files[0]; if(!file)return;
  if(file.size>2*1024*1024){status("baseline-status","Baseline file exceeds 2 MB.","error");return;}
  const id=selectedId,rev=selectedRevision;
  const button=e.currentTarget.querySelector("button");button.disabled=true;
  status("baseline-status","Validating and comparing baseline…");
  $("baseline-issues").replaceChildren();$("baseline-diff").replaceChildren();
  try {
    const data=new FormData();data.append("file",file);
    const response=await fetch(projectApi("/versions/"+rev+"/compare-baseline"),{method:"POST",body:data});
    const result=await response.json();
    if(!response.ok) throw new Error(result.error||"Comparison failed.");
    if(id!==selectedId||rev!==selectedRevision)return;
    renderQuality(result.baselineValidation,"baseline-status","baseline-issues","Uploaded baseline");
    if(result.diff){
      $("baseline-diff").append(el("h4","Differences: "+result.diff.breaking+" breaking · "+result.diff.review+" review · "+result.diff.nonBreaking+" non-breaking"));
      const details=el("div");details.id="baseline-diff-rows";$("baseline-diff").append(details);
      renderDiff(result.diff,"baseline-diff-rows");
    }else $("baseline-diff").append(el("p","Comparison blocked because either document failed supported validation checks.","hint"));
  }catch(err){if(id===selectedId&&rev===selectedRevision)status("baseline-status",err.message,"error");}
  finally{button.disabled=false;}
});
function scanMessage(result) {
  return (result.changed ? "Saved revision " : result.archiveDownloadSkipped?"Commit unchanged; reused revision ":"No structural changes; retained revision ")+result.revision+
    (result.sourceType==="GITHUB"?" · checked "+shortCommit(result.scannedCommitSha)+(result.archiveDownloadSkipped?" (archive download skipped)":""): "")+
    " · "+result.endpointCount+" operations · "+result.diff.breaking+" breaking change(s). "+
    (result.mongoStatus==="FAILED"?"Mongo mirror failed; SQL is safe. ":"")+
    (result.aiStatus==="FAILED"?"AI failed; deterministic contract retained. ":"")+
    (result.warnings.length?result.warnings.length+" scan warning(s).":"");
}
$("scan-form").addEventListener("submit",async e=>{
  e.preventDefault(); if(busy) return; setBusy(true); status("scan-status",sourceType==="GITHUB"?"Resolving branch and scanning pinned GitHub source…":"Scanning local Java sources…");
  try{
    const payload={sourceType,title:$("title").value,apiVersion:$("version").value,
      serverUrl:$("server").value,watch:$("watch").checked,ai:false};
    const requestAi=$("ai").checked;
    if(sourceType==="LOCAL")payload.path=$("path").value;
    else Object.assign(payload,{repository:$("repo").value,branch:$("branch").value,modulePath:$("module-path").value});
    const result=await api("/api/scan",payload);
    await refresh(); await selectProject(result.projectId,result.revision);
    status("scan-status",scanMessage(result),"success");
    if(requestAi)await enqueueAfterScan(result,"scan-status");
  }catch(e){status("scan-status",e.message,"error");}
  finally{setBusy(false);renderProjects();}
});
$("rescan").addEventListener("click",async()=>{
  if(busy||!selectedId)return; setBusy(true);status("project-status","Rescanning…");
  try{
    const requestAi=$("ai").checked;
    const result=await api(projectApi("/rescan"),{ai:false});
    await refresh();await selectProject(result.projectId,result.revision);status("project-status",scanMessage(result),"success");
    if(requestAi)await enqueueAfterScan(result,"project-status");
  }catch(e){status("project-status",e.message,"error");}finally{setBusy(false);renderProjects();}
});
$("toggle-watch").addEventListener("click",async()=>{
  const p=projects.find(x=>x.id===selectedId);if(!p||busy)return;
  setBusy(true);
  try{
    await api(projectApi("/watch"),{enabled:!p.watch},"PUT");await refresh();await selectProject(p.id,selectedRevision);
    status("project-status",p.watch?"Automatic scanning stopped.":"Automatic scanning enabled.","success");
  }catch(e){status("project-status",e.message,"error");}finally{setBusy(false);renderProjects();}
});
$("refresh").addEventListener("click",async()=>{
  try{await refresh();if(selectedId)await selectProject(selectedId);}catch(e){status("scan-status",e.message,"error");}
});
$("compare-form").addEventListener("submit",async e=>{
  e.preventDefault();
  try{const report=await api(projectApi("/compare?from="+$("from").value+"&to="+$("to").value));renderDiff(report);}
  catch(e){status("project-status",e.message,"error");}
});
$("download").addEventListener("click",()=>{
  if(!currentSpec)return;
  const url=URL.createObjectURL(new Blob([JSON.stringify(currentSpec,null,2)],{type:"application/json"}));
  const a=el("a");a.href=url;a.download="openapi-r"+selectedRevision+".json";document.body.append(a);a.click();a.remove();setTimeout(()=>URL.revokeObjectURL(url),2000);
});
$("browse-folder").addEventListener("click",async()=>{
  if(busy||browseLoading||sourceType!=="LOCAL")return;
  browseLoading=true;$("browse-folder").disabled=true;
  status("browse-status","Select the project folder in the desktop chooser. If needed, switch to the chooser window.");
  try {
    const result=await api("/api/local/browse",{initialPath:$("path").value});
    if(result.status==="SELECTED"&&sourceType==="LOCAL")$("path").value=result.path;
    status("browse-status",result.message,result.status==="SELECTED"?"success":result.status==="REJECTED"?"error":"");
  }catch(e){status("browse-status",e.message+" Enter the directory manually.","error");}
  finally{browseLoading=false;$("browse-folder").disabled=busy||sourceType!=="LOCAL"||settings.localBrowseEnabled===false;}
});
function renderReview(review,target) {
  const root=$(target); root.replaceChildren();
  const p=review.plan;
  root.append(el("p",review.status.replaceAll("_"," ")+" · "+p.endpointCount+" operations · "+p.breaking+" breaking · "+p.review+" require review","hint"));
  for(const note of review.notes||[])root.append(el("p",note,"hint"));
  if(review.aiSummary)root.append(el("div",review.aiSummary,"ai-draft"));
  const suggestions=new Map((review.suggestions||[]).map(s=>[s.findingId,s]));
  for(const f of p.findings){
    const item=el("div",undefined,"finding");
    const heading=el("div",undefined,"finding-title");
    heading.append(el("span",f.priority,"severity "+f.priority),el("strong",f.id+" · "+f.location,"route"));
    item.append(heading,el("p",f.action),el("p","Test idea: "+f.testIdea,"hint"));
    const a=suggestions.get(f.id);
    if(a){const draft=el("div",undefined,"ai-draft");draft.append(el("strong","AI draft · verify"),el("p",a.impact),el("p",a.recommendation),el("p","Suggested test: "+a.testIdea));item.append(draft);}
    root.append(item);
  }
  if(p.truncated)root.append(el("p","The review plan is bounded; inspect the full changes and warnings for remaining items.","hint"));
  if(!p.findings.length)root.append(el("p","No findings to review.","hint"));
}
$("review-generate").addEventListener("click",async()=>{
  if(!selectedId||!selectedRevision)return;
  const token=++reviewSequence;$("review-generate").disabled=true;
  status("review-status","Preparing review and test ideas…");$("review-result").replaceChildren();
  try{
    const report=await api(projectApi("/versions/"+selectedRevision+"/review"),{ai:$("review-ai").checked});
    if(token!==reviewSequence)return;
    renderReview(report,"review-result");status("review-status","Review prepared. Suggestions are not executed tests.","success");
  }catch(e){if(token===reviewSequence)status("review-status",e.message,"error");}
  finally{if(token===reviewSequence)$("review-generate").disabled=false;}
});
let aiJobs=[], aiJobsSignature="", jobsFetching=false;
function jobActive(job){return job.state==="QUEUED"||job.state==="RUNNING";}
function aiButtonState(){
  const latest=$("history").options[0];
  const running=aiJobs.some(j=>j.projectId===selectedId&&j.sourceRevision===selectedRevision&&jobActive(j));
  $("ai-enrich").disabled=busy||!settings.aiEnabled||!selectedId||!latest||Number(latest.value)!==selectedRevision||running;
}
function renderAiJobs(){
  const panel=$("ai-jobs-panel"),root=$("ai-jobs-list");
  panel.hidden=!settings.aiEnabled&&!aiJobs.length;
  const open=new Set([...root.querySelectorAll("details[open]")].map(d=>d.dataset.job));
  root.replaceChildren();
  if(!aiJobs.length){root.append(el("p","No AI jobs yet. Enable AI on a scan, or use Enrich with AI on a saved revision.","hint"));return;}
  const jobs=aiJobs.filter(jobActive).concat(aiJobs.filter(j=>!jobActive(j)).slice(0,8));
  for(const job of jobs){
    const item=el("article",undefined,"job-card"),title=el("div",undefined,"section-heading wrap");
    const project=projects.find(p=>p.id===job.projectId);
    const state=job.state.replaceAll("_"," ");
    const kind=jobActive(job)?"active":job.state==="ENRICHED"||job.state==="NO_WORK"?"success":job.state==="PARTIAL"?"review":"error";
    title.append(el("strong",(project?project.title:job.projectId.slice(0,10))+" · revision "+job.sourceRevision),el("span",state,"job-state "+kind));
    item.append(title);
    const p=job.progress||{};
    if(jobActive(job)&&p.total>0){
      const meter=el("progress");meter.max=p.total;meter.value=Math.min(p.processed,p.total);meter.setAttribute("aria-label","AI items processed");item.append(meter);
    }else if(jobActive(job)){
      const meter=el("progress");meter.setAttribute("aria-label","AI preparing");item.append(meter);
    }
    const progressText=p.total>0?p.processed+"/"+p.total+" processed · "+p.accepted+" accepted · "+p.cacheHits+" cached":"No items counted yet";
    item.append(el("p",progressText+" · "+date(job.updatedAt),"hint"));
    if(jobActive(job))item.append(el("p",p.message||"Preparing…","hint"));
    else if(job.state==="STALE")item.append(el("p","A newer contract exists; no stale AI result was saved.","hint"));
    else if(job.resultRevision)item.append(el("p","Saved revision "+job.resultRevision+" remains available.","hint"));
    if(job.warnings&&job.warnings.length){
      const detail=el("details");detail.dataset.job=job.id;detail.open=open.has(job.id)||job.state==="FAILED"||job.state==="PARTIAL";
      detail.append(el("summary","AI result details ("+job.warnings.length+")"));
      for(const w of job.warnings)detail.append(el("p",w,"job-note"));
      item.append(detail);
    }
    if(job.resultRevision&&project){
      const button=el("button","Open revision "+job.resultRevision,"secondary small");
      button.type="button";button.addEventListener("click",async()=>{try{await refresh();await selectProject(job.projectId,job.resultRevision);}catch(e){status("ai-jobs-status",e.message,"error");}});
      item.append(button);
    }
    root.append(item);
  }
}
async function refreshAiJobs(autoSelect=true){
  if(jobsFetching)return;
  jobsFetching=true;
  try{
    const old=new Map(aiJobs.map(j=>[j.id,j]));
    const list=await api("/api/ai/jobs");
    aiJobs=list;
    const signature=JSON.stringify(list);
    if(signature!==aiJobsSignature){aiJobsSignature=signature;renderAiJobs();}
    aiButtonState();
    if(autoSelect&&!busy){
      const finished=list.find(j=>old.has(j.id)&&jobActive(old.get(j.id))&&!jobActive(j)&&
        j.projectId===selectedId&&j.sourceRevision===selectedRevision&&j.resultRevision>j.sourceRevision);
      if(finished){await refresh();if(!busy&&selectedId===finished.projectId&&selectedRevision===finished.sourceRevision)await selectProject(finished.projectId);}
    }
    status("ai-jobs-status","");
  }catch(e){status("ai-jobs-status","Could not refresh AI jobs: "+e.message,"error");}
  finally{jobsFetching=false;}
}
async function queueAi(projectId,revision){
  const job=await api("/api/projects/"+encodeURIComponent(projectId)+"/versions/"+revision+"/ai-jobs",{requested:true});
  // Insert the receipt immediately, then poll server state; no model request blocks scan output.
  aiJobs=[job,...aiJobs.filter(j=>j.id!==job.id)];aiJobsSignature="";renderAiJobs();aiButtonState();
  await refreshAiJobs(false);return job;
}
async function enqueueAfterScan(result,statusId){
  try {await queueAi(result.projectId,result.revision);status(statusId,scanMessage(result)+" AI job queued; Swagger is available now.","success");}
  catch(e){status(statusId,scanMessage(result)+" Contract saved; AI job could not start: "+e.message,"error");}
}
$("ai-enrich").addEventListener("click",async()=>{
  if($("ai-enrich").disabled)return;
  try{await queueAi(selectedId,selectedRevision);status("project-status","AI job queued. You can continue using the saved contract.","success");}
  catch(e){status("project-status",e.message,"error");}
});
$("ai-jobs-refresh").addEventListener("click",()=>refreshAiJobs());
$("ai-test").addEventListener("click",async()=>{
  $("ai-test").disabled=true;status("ai-test-status","Testing Ollama/provider with a synthetic JSON request only…");
  try{
    const r=await api("/api/ai/test",{requested:true});
    status("ai-test-status",r.code+": "+r.message+(r.elapsedMs!==undefined?" ("+Math.round(r.elapsedMs/1000)+"s)":""),r.ok?"success":"error");
  }catch(e){status("ai-test-status",e.message,"error");}
  finally{$("ai-test").disabled=!settings.aiEnabled;}
});
async function pollJobs(){
  await refreshAiJobs();
  setTimeout(pollJobs,aiJobs.some(jobActive)?2500:8000);
}
async function init() {
  try {
    settings=await api("/api/settings");$("ai").disabled=!settings.aiEnabled;
    $("source-github").disabled=!settings.githubEnabled;
    $("browse-folder").disabled=settings.localBrowseEnabled===false;
    $("review-ai").disabled=!settings.aiReviewEnabled;
    $("storage").append(el("span",settings.aiReviewEnabled?"AI review enabled":"AI review optional","pill"+(settings.aiReviewEnabled?" active":"")));
    $("github-auth-hint").textContent=settings.githubTokenConfigured?"GitHub credential configured on server. Public/private repositories require appropriate read access.":"No GitHub token configured. Public repositories only; configure BUILDER_GITHUB_TOKEN on the server for private repositories.";
    $("storage").append(el("span",settings.githubEnabled?"GitHub enabled":"GitHub disabled","pill"+(settings.githubEnabled?" active":"")));
    $("ai-hint").textContent=settings.aiEnabled?(settings.aiExamplesEnabled?"AI examples enabled: bounded schema field names, types, constraints and enum values also go to the configured model. Use only an approved endpoint.":"Only endpoint method, path, and operation ID are sent to the configured model. Review AI drafts."):"AI is disabled. Enable it in the server configuration when needed.";
    $("storage").append(el("span","SQL history enabled","pill active"),el("span",settings.mongoEnabled?"MongoDB mirror enabled":"MongoDB mirror disabled","pill"+(settings.mongoEnabled?" active":"")));
    await refresh();
    $("ai-jobs-panel").hidden=!settings.aiEnabled;
    $("ai-test").disabled=!settings.aiEnabled;
    $("ai-job-config").textContent="Background enrichment · "+settings.aiBatchSize+" items per batch · "+settings.aiTimeoutSeconds+"s request timeout · "+settings.aiRetries+" retries · JSON mode "+(settings.aiJsonMode?"on":"off")+" · SQL cache "+(settings.aiCacheEnabled?"on":"off")+".";
    renderAiJobs();aiButtonState();pollJobs();
  } catch(e) { status("scan-status",e.message,"error"); }
}
$("runtime-form").addEventListener("submit",async e=>{
  e.preventDefault();const file=$("runtime-file").files[0];if(!file||!selectedId||!selectedRevision)return;
  if(file.size>2*1024*1024){status("runtime-status","Export exceeds 2 MB.","error");return;}
  const button=e.currentTarget.querySelector("button"),id=selectedId,rev=selectedRevision;button.disabled=true;status("runtime-status","Comparing runtime mappings…");$("runtime-results").replaceChildren();
  try{
    const data=new FormData();data.append("file",file);data.append("packagePrefix",$("runtime-package").value);
    const response=await fetch(projectApi("/versions/"+rev+"/runtime-mappings"),{method:"POST",body:data}),r=await response.json();
    if(!response.ok)throw new Error(r.error||"Runtime comparison failed.");
    if(id!==selectedId||rev!==selectedRevision)return;
    status("runtime-status",r.status+" · "+r.matchedCount+" matched · "+r.staticOnlyCount+" static only · "+r.runtimeOnlyCount+" runtime only",r.status==="MATCHED"?"success":"");
    const root=$("runtime-results");for(const w of r.warnings)root.append(el("p",w,"hint"));
    for(const [title,items] of [["Static only",r.staticOnly],["Runtime only",r.runtimeOnly],["Matched",r.matched]]){
      const details=el("details");details.open=title!=="Matched";details.append(el("summary",title+" ("+items.length+" shown)"));for(const item of items)details.append(el("p",item,"route"));root.append(details);
    }
  }catch(err){if(id===selectedId&&rev===selectedRevision)status("runtime-status",err.message,"error");}finally{button.disabled=false;}
});
init();
