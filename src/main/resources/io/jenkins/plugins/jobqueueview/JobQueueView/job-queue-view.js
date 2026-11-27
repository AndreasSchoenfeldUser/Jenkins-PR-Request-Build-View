/*
 * Periodically re-renders the job table of a Job Queue View.
 * Loaded as an adjunct (no inline script, Jenkins enforces a CSP).
 */
Behaviour.specify("#job-queue-view", "job-queue-view-refresh", 0, function (container) {
  const seconds = parseInt(container.dataset.refreshSeconds, 10);
  const url = container.dataset.refreshUrl;
  if (!url || !(seconds > 0)) {
    return;
  }

  function refresh() {
    if (document.hidden) {
      schedule();
      return;
    }
    fetch(url, { headers: { "X-Requested-With": "XMLHttpRequest" } })
      .then(function (rsp) {
        if (!rsp.ok) {
          throw new Error("HTTP " + rsp.status);
        }
        return rsp.text();
      })
      .then(function (html) {
        container.innerHTML = html;
        Behaviour.applySubtree(container, false);
      })
      .catch(function () {
        // keep the last rendered state, try again next time
      })
      .finally(schedule);
  }

  function schedule() {
    window.setTimeout(refresh, seconds * 1000);
  }

  schedule();
});
