"use strict";
const params = new URLSearchParams(location.search);
const project = params.get("project"), revision = params.get("revision");
const root = document.getElementById("swagger-ui");
if (!/^[a-f0-9]{64}$/.test(project || "") || !/^[1-9]\d{0,8}$/.test(revision || "")) {
    root.textContent="Invalid project or revision."; root.className="error";
} else if (typeof SwaggerUIBundle === "undefined") {
    root.textContent="Swagger UI assets could not be loaded. Open the JSON contract from the dashboard."; root.className="error";
} else {
    SwaggerUIBundle({
        url:"/api/projects/"+project+"/versions/"+revision+"/openapi.json",
        dom_id:"#swagger-ui",
        supportedSubmitMethods:[],
        validatorUrl:null,
        queryConfigEnabled:false,
        deepLinking:true
    });
}
