const lightbox = document.querySelector(".lightbox");
const lightboxImage = lightbox.querySelector(".lightbox-image");
const lightboxCaption = lightbox.querySelector(".lightbox-caption");
const closeButton = lightbox.querySelector(".lightbox-close");
let activeTrigger;
let closeTimer;

function closeLightbox() {
  if (!lightbox.open || lightbox.classList.contains("is-closing")) return;

  lightbox.classList.remove("is-visible");
  lightbox.classList.add("is-closing");
  closeTimer = window.setTimeout(() => lightbox.close(), 240);
}

document.querySelectorAll(".screenshot-trigger").forEach((trigger) => {
  trigger.addEventListener("click", () => {
    const image = trigger.querySelector("img");
    activeTrigger = trigger;
    lightboxImage.src = image.src;
    lightboxImage.alt = image.alt;
    lightboxCaption.textContent = image.alt;
    lightbox.showModal();
    window.requestAnimationFrame(() => lightbox.classList.add("is-visible"));
  });
});

closeButton.addEventListener("click", closeLightbox);

lightbox.addEventListener("cancel", (event) => {
  event.preventDefault();
  closeLightbox();
});

lightbox.addEventListener("click", (event) => {
  if (event.target === lightbox) closeLightbox();
});

lightbox.addEventListener("close", () => {
  window.clearTimeout(closeTimer);
  lightbox.classList.remove("is-visible", "is-closing");
  if (activeTrigger) activeTrigger.focus();
});

const reduceMotion = window.matchMedia("(prefers-reduced-motion: reduce)");

if (!reduceMotion.matches) {
  document.documentElement.classList.add("motion-enabled");

  const revealItems = document.querySelectorAll(
    ".section-intro, .feature-card, .preview-heading, .preview-item, .getting-card"
  );

  if ("IntersectionObserver" in window) {
    const revealObserver = new IntersectionObserver((entries, observer) => {
      entries.forEach((entry) => {
        if (entry.isIntersecting) {
          entry.target.classList.add("is-revealed");
          observer.unobserve(entry.target);
        }
      });
    }, { threshold: 0.14 });

    revealItems.forEach((item) => {
      item.classList.add("reveal");
      revealObserver.observe(item);
    });
  }

  const heroArt = document.querySelector(".hero-art");
  const parallaxLayers = heroArt.querySelectorAll(
    ".phone-main, .phone-back, .art-orbit, .hero-note"
  );
  const depth = new Map([
    [".phone-main", 0.45],
    [".phone-back", -0.65],
    [".orbit-one", -0.25],
    [".orbit-two", 0.35],
    [".note-top", 0.8],
    [".note-bottom", -0.7],
  ].map(([selector, factor]) => [heroArt.querySelector(selector), factor]));
  let pointerX = 0;
  let pointerY = 0;
  let ticking = false;

  function updateParallax() {
    const bounds = heroArt.getBoundingClientRect();
    const scrollY = Math.max(-14, Math.min(14, (bounds.top + bounds.height * 0.5 - window.innerHeight * 0.45) * -0.025));

    parallaxLayers.forEach((layer) => {
      const factor = depth.get(layer);
      layer.style.setProperty("--parallax-x", `${pointerX * factor}px`);
      layer.style.setProperty("--parallax-y", `${(scrollY + pointerY) * factor}px`);
    });

    ticking = false;
  }

  function scheduleParallax() {
    if (!ticking) {
      window.requestAnimationFrame(updateParallax);
      ticking = true;
    }
  }

  heroArt.addEventListener("pointermove", (event) => {
    const bounds = heroArt.getBoundingClientRect();
    pointerX = ((event.clientX - bounds.left) / bounds.width - 0.5) * 18;
    pointerY = ((event.clientY - bounds.top) / bounds.height - 0.5) * 12;
    scheduleParallax();
  });

  heroArt.addEventListener("pointerleave", () => {
    pointerX = 0;
    pointerY = 0;
    scheduleParallax();
  });

  window.addEventListener("scroll", scheduleParallax, { passive: true });
}
