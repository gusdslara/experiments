<script lang="ts">
	let {
		label,
		step = 1,
		count = $bindable(0)
	}: {
		label: string;
		step?: number;
		count?: number;
	} = $props();

	let doubled = $derived(count * 2);
	let parity = $derived(count % 2 === 0 ? 'even' : 'odd');
</script>

<div class="rounded-2xl border border-slate-800 bg-slate-900/70 p-6 shadow-sm">
	<div class="flex items-center justify-between">
		<h2 class="text-sm font-medium tracking-wide text-slate-400 uppercase">{label}</h2>
		<span
			class="rounded-full bg-slate-800 px-2.5 py-0.5 text-xs font-medium text-orange-300"
		>
			{parity}
		</span>
	</div>

	<div class="mt-4 flex items-baseline gap-4">
		<span class="text-4xl font-semibold tabular-nums text-white">{count}</span>
		<span class="text-sm text-slate-400">× 2 = <strong class="text-slate-200">{doubled}</strong></span>
	</div>

	<div class="mt-5 flex items-center gap-2">
		<button
			type="button"
			onclick={() => (count -= step)}
			class="rounded-lg border border-slate-700 bg-slate-800 px-3.5 py-1.5 text-sm font-medium text-slate-100 transition hover:bg-slate-700"
		>
			− {step}
		</button>
		<button
			type="button"
			onclick={() => (count += step)}
			class="rounded-lg bg-orange-500 px-3.5 py-1.5 text-sm font-medium text-white transition hover:bg-orange-400"
		>
			+ {step}
		</button>
		<button
			type="button"
			onclick={() => (count = 0)}
			class="ml-auto rounded-lg px-3 py-1.5 text-sm text-slate-400 transition hover:text-slate-200"
		>
			Reset
		</button>
	</div>
</div>
