(function () {
  var root = document.documentElement;
  // Theme toggle (dark by default; remembered per browser when storage is available).
  var tbtn = document.querySelector(".themetoggle");
  if (tbtn) tbtn.addEventListener("click", function () {
    var next = root.getAttribute("data-theme") === "dark" ? "light" : "dark";
    root.setAttribute("data-theme", next);
    try { localStorage.setItem("ffx-theme", next); } catch (e) {}
  });
  // Mobile navigation.
  var nbtn = document.querySelector(".navtoggle");
  if (nbtn) nbtn.addEventListener("click", function () { document.body.classList.toggle("nav-open"); });
  // Sidebar filter.
  var input = document.querySelector(".navsearch input");
  if (input) input.addEventListener("input", function () {
    var q = input.value.trim().toLowerCase();
    document.querySelectorAll(".navtree li").forEach(function (li) {
      li.style.display = !q || li.textContent.toLowerCase().indexOf(q) >= 0 ? "" : "none";
    });
    document.querySelectorAll(".navtree .navgroup").forEach(function (g) {
      var any = Array.prototype.some.call(g.querySelectorAll("li"), function (li) { return li.style.display !== "none"; });
      g.style.display = any ? "" : "none";
    });
  });
  // Keep the current page visible in the sidebar.
  var cur = document.querySelector(".navtree li.current");
  if (cur && cur.scrollIntoView) cur.scrollIntoView({ block: "center" });
  // Reading progress + back-to-top.
  var bar = document.querySelector(".progress span");
  var top = document.querySelector(".totop");
  function onScroll() {
    var h = document.documentElement.scrollHeight - window.innerHeight;
    var p = h > 0 ? window.scrollY / h : 0;
    if (bar) bar.style.width = (p * 100).toFixed(1) + "%";
    if (top) top.classList.toggle("show", window.scrollY > 600);
  }
  window.addEventListener("scroll", onScroll, { passive: true });
  onScroll();
  if (top) top.addEventListener("click", function () { window.scrollTo({ top: 0, behavior: "smooth" }); });
  // Highlight the current section in the on-page table of contents.
  var links = Array.prototype.slice.call(document.querySelectorAll(".page-toc a"));
  var targets = links.map(function (a) { return document.getElementById(decodeURIComponent(a.hash.slice(1))); });
  if ("IntersectionObserver" in window && links.length) {
    var io = new IntersectionObserver(function (entries) {
      entries.forEach(function (e) {
        if (e.isIntersecting) {
          links.forEach(function (a) { a.classList.remove("active"); });
          var i = targets.indexOf(e.target);
          if (i >= 0) links[i].classList.add("active");
        }
      });
    }, { rootMargin: "0px 0px -70% 0px" });
    targets.forEach(function (t) { if (t) io.observe(t); });
  }
  // Copy buttons on code blocks.
  document.querySelectorAll("pre").forEach(function (pre) {
    var b = document.createElement("button");
    b.className = "copy"; b.type = "button"; b.textContent = "Copy";
    b.addEventListener("click", function () {
      var txt = pre.innerText.replace(/\nCopy$/, "");
      if (navigator.clipboard) navigator.clipboard.writeText(txt).then(function () {
        b.textContent = "Copied"; setTimeout(function () { b.textContent = "Copy"; }, 1200);
      });
    });
    pre.appendChild(b);
  });
})();
