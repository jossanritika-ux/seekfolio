// Assistant panel, bottom right. Prototype: it answers from what the app already has, using fixed rules.
// No AI service is called, nothing leaves the browser, and it never sends or applies for you.
export function createAssistant(h) {
  const { esc } = h;
  const chat = []; // kept in memory only
  let open = false;
  const root = document.createElement("div");
  root.className = "asst";
  document.body.appendChild(root);

  const jobs = (list) => list.map((j) => ({ label: `${j.company} · ${j.title}`, go: `live/${j.id}` }));
  const count = (n, word) => `${n} ${word}${n === 1 ? "" : "s"}`;

  function answer(q) {
    const t = q.toLowerCase();
    const data = h.data();
    if (/\b(send|apply for me|submit|email (them|him|her))\b/.test(t)) return { text: "I don’t send messages or submit applications. I can open the job so you can do it yourself.", links: jobs(data.best.slice(0, 2)) };
    if (/need|today|follow|remind|to.?do/.test(t)) return data.todo.length ? { text: `${count(data.todo.length, "thing")} waiting on you:\n• ${data.todo.join("\n• ")}`, links: [{ label: "Open Today", go: "today" }] } : { text: "Nothing is waiting on you right now.", links: [] };
    if (/applied|application|status|interview|repl/.test(t)) return { text: `Your applications: ${data.statuses}. These come from your own updates; I can’t read your inbox.`, links: [{ label: "Open Applied", go: "applied" }] };
    if (data.loading) return { text: "I’m still loading the job postings. Ask me again in a few seconds.", links: [] };
    const company = data.companies.find((c) => t.includes(c.toLowerCase()));
    if (company) { const list = data.all.filter((j) => j.company === company); return { text: list.length ? `${count(list.length, "posting")} at ${company} match your job titles.` : `Nothing at ${company} matches your job titles right now.`, links: jobs(list.slice(0, 4)) }; }
    if (/tailor|resume|cover|letter/.test(t)) return { text: "Open a job and choose Tailor resume. I only reword what’s already in your resume, and you approve every change.", links: jobs(data.best.slice(0, 3)) };
    if (/know|referr|connect|who|people|contact/.test(t)) return data.known.length ? { text: "Open a job, then Reach out, to see who you know there.", links: data.known.map(({ j, n }) => ({ label: `${j.company} · ${count(n, "person").replace("persons", "people")}`, go: `live/${j.id}` })) } : { text: "I don’t see anyone you know at these companies.", links: [{ label: "Import connections", go: "profile/accounts" }] };
    if (/new|recent|latest|fresh|hour|posted/.test(t)) return data.recent.length ? { text: `${count(data.recent.length, "matching job")} posted in the last 24 hours:`, links: jobs(data.recent.slice(0, 4)) } : { text: "Nothing new for your job titles in the last 24 hours. These are your newest matches:", links: jobs(data.all.slice(0, 3)) };
    if (/best|match|fit|recommend|suggest|job|role/.test(t)) return data.best.length ? { text: "These meet the most of your fit rules:", links: jobs(data.best.slice(0, 4)) } : { text: "No postings match your job titles. Try unselecting some.", links: [{ label: "Open Jobs", go: "jobs" }] };
    return { text: "I can help with new jobs, best matches, who you know, what needs you today, your applications, and tailoring your resume.", links: [] };
  }

  const ideas = ["What’s new?", "Best matches for me", "Who do I know?", "What needs me today?"];

  function draw() {
    root.innerHTML = `${open ? `<section class="asst-panel" role="dialog" aria-label="SeekFolio assistant">
      <header class="row between"><h2 class="t-heading-16">SeekFolio assistant</h2><button class="btn ghost sm" data-as="toggle" aria-label="Close assistant">✕</button></header>
      <div class="asst-log" aria-live="polite">
        <p class="asst-msg">Hi ${esc(h.name())}, ask me about your job search. Nothing is sent without your click.</p>
        ${chat.map((m) => `<p class="asst-msg ${m.me ? "me" : ""}">${esc(m.text)}</p>${(m.links || []).map((l) => `<button class="asst-link" data-as="go" data-v="${esc(l.go)}">${esc(l.label)} →</button>`).join("")}`).join("")}
      </div>
      <div class="asst-ideas">${ideas.map((i) => `<button class="chip" data-as="idea">${i}</button>`).join("")}</div>
      <form class="asst-form"><input class="input" name="q" aria-label="Ask the assistant" placeholder="Ask about jobs, referrals…" autocomplete="off" maxlength="200"><button class="btn primary" type="submit">Ask</button></form>
    </section>` : ""}
    <button class="asst-fab" data-as="toggle" aria-expanded="${open}" aria-label="${open ? "Close" : "Open"} assistant"><svg viewBox="0 0 24 24" width="24" height="24" aria-hidden="true"><path fill="currentColor" d="M12 2l1.9 5.6L19.5 9.5l-5.6 1.9L12 17l-1.9-5.6L4.5 9.5l5.6-1.9zM19 14l.9 2.6 2.6.9-2.6.9L19 21l-.9-2.6-2.6-.9 2.6-.9z"/></svg></button>`;
    const log = root.querySelector(".asst-log");
    if (log) log.scrollTop = log.scrollHeight;
  }

  function ask(q) {
    chat.push({ me: true, text: q }, answer(q));
    draw();
    root.querySelector("input")?.focus();
  }

  root.addEventListener("click", (e) => {
    e.stopPropagation();
    const el = e.target.closest("[data-as]");
    if (!el) return;
    if (el.dataset.as === "toggle") { open = !open; draw(); root.querySelector(open ? "input" : ".asst-fab").focus(); }
    else if (el.dataset.as === "idea") ask(el.textContent);
    else if (el.dataset.as === "go") { if (matchMedia("(max-width: 800px)").matches) { open = false; draw(); } h.go(el.dataset.v); }
  });
  root.addEventListener("submit", (e) => { e.preventDefault(); const q = e.target.q.value.trim(); if (q) ask(q); });
  root.addEventListener("keydown", (e) => { e.stopPropagation(); if (e.key === "Escape" && open) { open = false; draw(); root.querySelector(".asst-fab").focus(); } });

  draw();
  return { show: (on) => { root.hidden = !on; } };
}
