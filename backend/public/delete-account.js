// Formulario de /borrar-cuenta y /delete-account. Los textos van en los data-* de #box, según el idioma.
const $ = (id) => document.getElementById(id);
const box = $("box"), ask = $("ask"), confirmForm = $("confirm"), msg = $("msg");

function say(key, bad) {
  msg.textContent = box.dataset[key];
  msg.className = bad ? "bad" : "";
}

async function post(path, body, form, onNetworkError) {
  const buttons = form.querySelectorAll("button");
  buttons.forEach((b) => { b.disabled = true; });
  try {
    const r = await fetch(path, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ ...body, lang: document.documentElement.lang }),
    });
    if (r.ok) return true;
    say(r.status === 429 ? "many" : r.status === 400 ? "bad" : "err", true);
  } catch {
    say(onNetworkError, true);
  } finally {
    buttons.forEach((b) => { b.disabled = false; });
  }
  return false;
}

ask.addEventListener("submit", async (e) => {
  e.preventDefault();
  if (!await post("/auth/delete-request", { email: $("email").value }, ask, "err")) return;
  ask.hidden = true;
  confirmForm.hidden = false;
  say("sent");
  $("code").focus();
});

confirmForm.addEventListener("submit", async (e) => {
  e.preventDefault();
  if (!await post("/auth/delete-confirm", { email: $("email").value, code: $("code").value }, confirmForm, "unsure")) return;
  confirmForm.hidden = true;
  say("done");
});

$("back").addEventListener("click", () => {
  confirmForm.hidden = true;
  ask.hidden = false;
  $("code").value = "";
  msg.textContent = "";
  $("email").focus();
});
