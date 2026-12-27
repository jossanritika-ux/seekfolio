// Stand-in for an employer's careers page. All sample companies are fictional; nothing is sent or stored.
    import { JOBS } from "./data.js";
    import { logoImg } from "./logos.js";
    import { footerHtml } from "./site-footer.js";
    import "./analytics.js";
    const j = JOBS.find((x) => x.id === new URLSearchParams(location.search).get("job")) || JOBS[0];
    document.title = `${j.company} careers · sample page`;
    const field = (label, value) => `<div class="fieldrow"><label class="eyebrow">${label}</label><input class="fieldbox" value="${value}" readonly></div>`;
    document.getElementById("page").innerHTML = `
      <div class="banner warn"><span class="t-body-14">Sample page for a fictional company. Nothing you do here is sent.</span></div>
      <div class="row" style="gap:16px;margin-top:32px"><span class="mono has-logo">${j.mono}${logoImg(j.company)}</span><div><div class="eyebrow">${j.company} · Careers</div><h1 class="t-heading-28">${j.title}</h1></div></div>
      <p class="t-body-14 muted" style="margin-top:12px">${j.meta}</p>
      <form class="panel" style="margin-top:24px" id="form"><h2 class="t-heading-20">Apply for this job</h2>
        <div style="margin-top:12px">${field("Name", "Ritika Jossan")}${field("Email", "ritika.jossan@example.com")}${field("Portfolio", "ritikajossan.design")}${field("Resume", "Ritika Jossan – Resume.pdf")}</div>
        <button class="btn primary" style="margin-top:24px">Submit application</button>
      </form>${footerHtml()}`;
    document.getElementById("form").addEventListener("submit", (e) => {
      e.preventDefault();
      e.target.innerHTML = `<h2 class="t-heading-20">Application received (sample)</h2><p class="t-body-15 muted" style="margin-top:8px">Close this tab and go back to SeekFolio, then choose “Yes, mark applied”.</p>`;
    });
