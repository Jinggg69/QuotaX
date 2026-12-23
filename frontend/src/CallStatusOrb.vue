<script setup lang="ts">
defineProps<{ settled: boolean }>()
</script>

<template>
  <span class="orb" :class="{ settled }" aria-hidden="true">
    <span class="liquid"><i /><i /><i /></span>
    <svg width="21" height="21" viewBox="0 0 24 24" fill="none" stroke="currentColor"
      stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
      <path d="m4 12 5 5L20 6" pathLength="1" />
    </svg>
  </span>
</template>

<style scoped>
.orb { width: 40px; height: 40px; flex: none; display: grid; place-items: center; position: relative; border-radius: 50%; background: var(--success-soft); color: var(--success); }
.liquid {
  position: absolute; inset: 0; border-radius: 50%; overflow: hidden; isolation: isolate;
  background: linear-gradient(138deg, #bceee5 4%, #42b9b3 47%, #17746f 82%);
  box-shadow: inset 0 -2px 6px #10576942;
  transition: opacity .24s, transform .32s cubic-bezier(.2, .8, .25, 1);
}
.liquid i { position: absolute; inset: 0; border-radius: 46% 54% 51% 49% / 36% 37% 63% 64%; transform-origin: 48% 50%; }
.liquid i:first-child { background: radial-gradient(ellipse at 76% 68%, #2356ac, #1d559270 40%, transparent 67%); }
.liquid i:nth-child(2) { inset: 8% 10% 15% 7%; background: radial-gradient(ellipse at 25% 18%, #edfff7 4%, #97feeb 29%, #4bcfc66e 58%, transparent 80%); filter: blur(1px); }
.liquid i:last-child { inset: 12% -18% 21% -16%; border-bottom: 3px solid #b7ffecb0; transform: rotate(-38deg); filter: blur(1px); }
.liquid::after {
  content: ''; position: absolute; inset: 0; border-radius: 50%;
  background: radial-gradient(ellipse at 32% 16%, #f7ffffaa, transparent 36%), linear-gradient(40deg, #0c575a4f, transparent 40%);
  box-shadow: inset 0 1px 2px #ebfffeb5;
}
path { stroke-dasharray: 1; stroke-dashoffset: 1; transition: stroke-dashoffset .25s .09s ease-out; }
.orb:not(.settled) { animation: breathe 1.32s ease-in-out infinite; }
.orb:not(.settled) i:first-child { animation: turn 1.8s linear infinite; }
.orb:not(.settled) i:nth-child(2) { animation: turn 1.32s linear infinite reverse; }
.orb:not(.settled) i:last-child { animation: wave 1.5s ease-in-out infinite alternate; }
.settled .liquid { transform: scale(.55); opacity: 0; }
.settled path { stroke-dashoffset: 0; }
@keyframes breathe {
  0%, 100% { transform: scale(.95); }
  50% { transform: scale(1); box-shadow: 0 0 0 5px var(--data-soft); }
}
@keyframes turn { to { transform: rotate(1turn); } }
@keyframes wave { to { transform: rotate(132deg) translateY(-8%); border-radius: 45% 38% 65% 42%; } }
</style>
