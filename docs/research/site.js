document.addEventListener("play", (event) => {
  for (const audio of document.querySelectorAll("audio")) if (audio !== event.target) audio.pause();
}, true);

const here = document.querySelector("header [aria-current]");
if (here) here.closest("nav").scrollLeft = here.offsetLeft - 60;

for (const input of document.querySelectorAll("[data-filter]")) {
  const line = input.closest(".find");
  const rows = [...document.querySelectorAll(`#${input.dataset.filter} :is(tbody tr, li)`)];
  line.hidden = false;
  input.addEventListener("input", () => {
    const word = input.value.trim().toLowerCase();
    let shown = 0;
    for (const row of rows) {
      row.hidden = !(row.cells?.[0] ?? row).textContent.toLowerCase().includes(word);
      if (!row.hidden) shown++;
    }
    for (const part of document.querySelectorAll(`#${input.dataset.filter} section`)) part.hidden = !part.querySelector("li:not([hidden])");
    line.querySelector("[role=status]").textContent = word ? `${shown} of ${rows.length} languages` : "";
  });
}

const colours = document.querySelector("#colours");
colours.closest("label").hidden = false;
colours.value = document.documentElement.dataset.theme || "";
colours.addEventListener("change", () => {
  if (colours.value) document.documentElement.dataset.theme = colours.value;
  else delete document.documentElement.dataset.theme;
  try {
    if (colours.value) localStorage.setItem("colours", colours.value);
    else localStorage.removeItem("colours");
  } catch { /* private window: the choice lasts until the page closes */ }
});

const ask = document.querySelector("#ask");
if (ask) {
  let all;
  const show = async () => {
    all ??= await (await fetch("picker.json")).json();
    const [answer, example, letters] = all[ask.value];
    document.querySelector(".answer").innerHTML = answer;
    document.querySelector("#letters-wrong").innerHTML = letters;
    document.querySelector("#shown").innerHTML = example;
  };
  ask.addEventListener("change", show);
  // A browser keeps the choice when you come back to the page
  if (!ask.selectedOptions[0]?.defaultSelected) show();
}

const openTarget = () => {
  const target = location.hash.length > 1 && document.getElementById(decodeURIComponent(location.hash.slice(1)));
  const closed = target && target.closest("details:not([open])");
  if (!closed) return;
  closed.open = true;
  target.scrollIntoView();
};
addEventListener("hashchange", openTarget);
openTarget();
