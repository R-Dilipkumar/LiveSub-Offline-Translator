document.addEventListener("play", (event) => {
  for (const audio of document.querySelectorAll("audio")) if (audio !== event.target) audio.pause();
}, true);

const here = document.querySelector("header [aria-current]");
if (here) here.closest("nav").scrollLeft = here.offsetLeft - 60;

for (const input of document.querySelectorAll("[data-filter]")) {
  const line = input.closest(".find");
  const rows = [...document.querySelectorAll(`#${input.dataset.filter} tbody tr`)];
  line.hidden = false;
  input.addEventListener("input", () => {
    const word = input.value.trim().toLowerCase();
    let shown = 0;
    for (const row of rows) {
      row.hidden = !row.cells[0].textContent.toLowerCase().includes(word);
      if (!row.hidden) shown++;
    }
    line.querySelector("[role=status]").textContent = word ? `${shown} of ${rows.length} languages` : "";
  });
}
