// The settings page works without this: blank rows fill the fields up to the limit, and clearing a row removes its
// field. With it, the page shows only the fields someone has, with buttons to remove one and to add another.
(() => {
    const editor = document.querySelector(".field-editor");
    if (!editor) {
        return;
    }
    const rows = editor.querySelector(".field-rows");
    const add = editor.querySelector(".field-add");
    const max = Number(editor.dataset.max);
    const first = rows.querySelector(".field-row");
    if (!first) {
        return;
    }

    // Copied before the blank rows go, so that a row can still be added after every one has been removed.
    const template = first.cloneNode(true);
    template.removeAttribute("data-blank");
    // The value attribute too, which a copied row would otherwise go back to if the form were reset.
    template.querySelectorAll("input").forEach((input) => {
        input.removeAttribute("value");
        input.value = "";
    });
    template.querySelectorAll(".field-verified").forEach((mark) => mark.remove());
    template.querySelector(".field-remove").hidden = false;

    rows.querySelectorAll(".field-row[data-blank]").forEach((row) => row.remove());
    rows.querySelectorAll(".field-remove").forEach((button) => (button.hidden = false));
    add.hidden = false;

    // Disabled rather than hidden at the limit, so it's clear where adding went. An account over a lowered limit keeps
    // its fields, but can't add more.
    const update = () => {
        add.disabled = rows.children.length >= max;
        // The labels name each row by its place, which changes as rows come and go.
        [...rows.children].forEach((row, index) => {
            const number = index + 1;
            row.querySelector(".field-name-label").textContent = `Field name ${number}`;
            row.querySelector(".field-value-label").textContent = `Field value ${number}`;
            row.querySelector(".field-remove").setAttribute("aria-label", `Remove field ${number}`);
        });
    };

    rows.addEventListener("click", (event) => {
        const button = event.target.closest(".field-remove");
        if (!button) {
            return;
        }
        const row = button.closest(".field-row");
        // Focus would otherwise fall back to the top of the page with the button that had it.
        const next = row.nextElementSibling ?? row.previousElementSibling;
        row.remove();
        update();
        // Add is disabled with no rows left only when the limit is none, and a disabled button can't take focus, so the
        // fields' box takes it, where a screen reader reads its legend.
        let target = next?.querySelector(".field-remove") ?? add;
        if (target.disabled) {
            editor.tabIndex = -1;
            target = editor;
        }
        target.focus();
    });

    add.addEventListener("click", () => {
        if (rows.children.length >= max) {
            return;
        }
        const row = template.cloneNode(true);
        rows.append(row);
        update();
        row.querySelector("input").focus();
    });

    update();
})();
