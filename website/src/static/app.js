// Keyboard hints name the keys of the visitor's platform
const platform = navigator.userAgentData?.platform || navigator.platform || "";
if (/mac|iphone|ipad/i.test(platform)) {
  for (const key of document.querySelectorAll("kbd[data-mac]")) {
    key.textContent = key.dataset.mac;
  }
  for (const element of document.querySelectorAll("[data-mac-title]")) {
    element.title = element.dataset.macTitle;
  }
}

// Theme: follows the system until the visitor picks one, which is remembered
const themeToggle = document.querySelector(".theme-toggle");
if (themeToggle) {
  const systemDark = window.matchMedia("(prefers-color-scheme: dark)");
  const current = () => document.documentElement.dataset.theme ?? (systemDark.matches ? "dark" : "light");
  const label = () => {
    const next = current() === "dark" ? "light" : "dark";
    themeToggle.setAttribute("aria-label", `Switch to ${next} theme`);
    themeToggle.title = `Switch to ${next} theme`;
  };
  label();
  systemDark.addEventListener("change", label);
  themeToggle.addEventListener("click", () => {
    const next = current() === "dark" ? "light" : "dark";
    document.documentElement.dataset.theme = next;
    try {
      localStorage.setItem("pickleflow-theme", next);
    } catch {
      // private browsing: the choice lasts for this page only
    }
    label();
  });
}

// Mobile navigation
const navToggle = document.querySelector(".nav-toggle");
const primaryNav = document.getElementById("primary-nav");
if (navToggle && primaryNav) {
  const setOpen = (open) => {
    primaryNav.classList.toggle("is-open", open);
    navToggle.setAttribute("aria-expanded", String(open));
    navToggle.setAttribute("aria-label", open ? "Close menu" : "Open menu");
  };
  navToggle.addEventListener("click", () => setOpen(!primaryNav.classList.contains("is-open")));
  primaryNav.addEventListener("click", (event) => {
    if (event.target.closest("a")) setOpen(false);
  });
  document.addEventListener("keydown", (event) => {
    if (event.key === "Escape") setOpen(false);
  });
}

// Tabs, with arrow keys moving between them
for (const tabRoot of document.querySelectorAll("[data-tabs]")) {
  const buttons = [...tabRoot.querySelectorAll(":scope > .tab-bar [data-tab]")];
  const panels = [...tabRoot.querySelectorAll(":scope > [data-panel]")];
  const select = (btn, focus) => {
    for (const b of buttons) {
      const active = b === btn;
      b.classList.toggle("is-active", active);
      b.setAttribute("aria-selected", String(active));
      b.tabIndex = active ? 0 : -1;
    }
    for (const p of panels) {
      const active = p.dataset.panel === btn.dataset.tab;
      p.classList.toggle("is-active", active);
      p.hidden = !active;
    }
    if (focus) btn.focus();
  };
  buttons.forEach((btn, index) => {
    btn.addEventListener("click", () => select(btn, false));
    btn.addEventListener("keydown", (event) => {
      const step = { ArrowRight: 1, ArrowLeft: -1 }[event.key];
      if (step) {
        event.preventDefault();
        select(buttons[(index + step + buttons.length) % buttons.length], true);
      }
    });
  });
}

// A link to one file of a tabbed example opens that file's tab as it scrolls there
for (const link of document.querySelectorAll("[data-open-tab]")) {
  link.addEventListener("click", () => {
    document.querySelector(`[data-tab="${link.dataset.openTab}"]`)?.click();
  });
}

// Copy buttons
for (const btn of document.querySelectorAll("[data-copy]")) {
  btn.addEventListener("click", async () => {
    const original = btn.textContent;
    try {
      await navigator.clipboard.writeText(btn.dataset.copy ?? "");
      btn.textContent = "Copied";
    } catch {
      btn.textContent = "Press ⌘C";
    }
    setTimeout(() => {
      btn.textContent = original;
    }, 1500);
  });
}

// Docs: mark the section being read in the sidebar
const toc = document.querySelector("[data-toc]");
if (toc && "IntersectionObserver" in window) {
  const links = new Map([...toc.querySelectorAll("a")].map((a) => [decodeURIComponent(a.hash.slice(1)), a]));
  const headings = [...links.keys()].map((id) => document.getElementById(id)).filter(Boolean);
  const visible = new Set();
  const update = () => {
    const current = headings.find((h) => visible.has(h)) ?? null;
    for (const [id, link] of links) {
      link.classList.toggle("is-current", current !== null && current.id === id);
    }
  };
  const observer = new IntersectionObserver(
    (entries) => {
      for (const entry of entries) {
        if (entry.isIntersecting) visible.add(entry.target);
        else visible.delete(entry.target);
      }
      update();
    },
    { rootMargin: "-72px 0px -60% 0px" }
  );
  headings.forEach((h) => observer.observe(h));
}

// Playground: the editor and the WebAssembly parser load when it comes near the screen
const playground = document.querySelector(".playground");
if (playground) {
  let started = false;
  const start = () => {
    if (started) return;
    started = true;
    import("./playground.js")
      .then(({ mount }) => mount(playground))
      .catch((err) => {
        const status = document.getElementById("pgStatus");
        if (status) {
          status.textContent = "Unavailable";
          status.dataset.state = "error";
        }
        console.info("PickleFlow playground unavailable:", err);
      });
  };
  // also when someone reaches for it before it scrolls into view
  playground.addEventListener("focusin", start, { once: true });
  playground.addEventListener("pointerover", start, { once: true });
  if ("IntersectionObserver" in window) {
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((entry) => entry.isIntersecting)) {
          observer.disconnect();
          start();
        }
      },
      { rootMargin: "800px 0px" }
    );
    observer.observe(playground);
  } else {
    start();
  }
}
