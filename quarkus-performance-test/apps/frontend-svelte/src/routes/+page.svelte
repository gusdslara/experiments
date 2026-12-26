<script lang="ts">
	import CounterCard from '#lib/components/CounterCard.svelte';

	type Task = {
		id: number;
		title: string;
		done: boolean;
	};

	let count = $state(0);
	let step = $state(1);
	let draft = $state('');
	let filter = $state<'all' | 'active' | 'done'>('all');
	let nextId = 4;

	let tasks = $state<Task[]>([
		{ id: 1, title: 'Try $state and $derived runes', done: true },
		{ id: 2, title: 'Style components with Tailwind v4', done: true },
		{ id: 3, title: 'Add your first SvelteKit route', done: false }
	]);

	let filteredTasks = $derived.by(() => {
		if (filter === 'active') return tasks.filter((t) => !t.done);
		if (filter === 'done') return tasks.filter((t) => t.done);
		return tasks;
	});

	let completedCount = $derived(tasks.filter((t) => t.done).length);
	let remainingCount = $derived(tasks.length - completedCount);

	$effect(() => {
		document.title = remainingCount > 0 ? `(${remainingCount}) Svelte 5 Runes + Tailwind` : 'Svelte 5 Runes + Tailwind';
	});

	function addTask(event: SubmitEvent) {
		event.preventDefault();
		const title = draft.trim();
		if (!title) return;
		tasks.push({ id: nextId++, title, done: false });
		draft = '';
	}

	function removeTask(id: number) {
		tasks = tasks.filter((t) => t.id !== id);
	}
</script>

<main class="min-h-screen bg-slate-950 px-6 py-12 text-slate-100">
	<div class="mx-auto max-w-2xl space-y-8">
		<header class="space-y-2">
			<div class="inline-flex items-center gap-2 rounded-full border border-orange-500/30 bg-orange-500/10 px-3 py-1 text-xs font-medium text-orange-300">
				Svelte 5 Runes · SvelteKit · Tailwind CSS v4
			</div>
			<h1 class="text-3xl font-bold tracking-tight text-white">Local Dev Starter</h1>
			<p class="text-sm text-slate-400">
				Interactive check using <code class="text-orange-300">$state</code>,
				<code class="text-orange-300">$derived</code>,
				<code class="text-orange-300">$derived.by</code>,
				<code class="text-orange-300">$effect</code>,
				<code class="text-orange-300">$props</code>, and
				<code class="text-orange-300">$bindable</code>.
			</p>
		</header>

		<section class="space-y-3">
			<CounterCard label="Reactive Counter" {step} bind:count />
			<div class="flex items-center gap-3 px-1 text-sm text-slate-400">
				<label for="step-range">Step size:</label>
				<input
					id="step-range"
					type="range"
					min="1"
					max="10"
					bind:value={step}
					class="accent-orange-500"
				/>
				<span class="font-medium tabular-nums text-slate-200">{step}</span>
			</div>
		</section>

		<section class="rounded-2xl border border-slate-800 bg-slate-900/70 p-6 shadow-sm">
			<div class="flex flex-wrap items-center justify-between gap-2">
				<h2 class="text-sm font-medium tracking-wide text-slate-400 uppercase">Tasks</h2>
				<span class="text-xs text-slate-400">
					{completedCount}/{tasks.length} done
				</span>
			</div>

			<form onsubmit={addTask} class="mt-4 flex gap-2">
				<input
					type="text"
					bind:value={draft}
					placeholder="Add a task..."
					class="flex-1 rounded-lg border border-slate-700 bg-slate-950 px-3.5 py-2 text-sm text-white placeholder-slate-500 focus:border-orange-500 focus:outline-none"
				/>
				<button
					type="submit"
					class="rounded-lg bg-orange-500 px-4 py-2 text-sm font-medium text-white transition hover:bg-orange-400"
				>
					Add
				</button>
			</form>

			<div class="mt-4 flex gap-1.5">
				{#each ['all', 'active', 'done'] as f (f)}
					<button
						type="button"
						onclick={() => (filter = f as 'all' | 'active' | 'done')}
						class="rounded-md px-2.5 py-1 text-xs font-medium capitalize transition {filter === f
							? 'bg-slate-700 text-white'
							: 'text-slate-400 hover:bg-slate-800 hover:text-slate-200'}"
					>
						{f}
					</button>
				{/each}
			</div>

			<ul class="mt-4 divide-y divide-slate-800">
				{#each filteredTasks as task (task.id)}
					<li class="flex items-center gap-3 py-2.5">
						<input
							type="checkbox"
							bind:checked={task.done}
							class="h-4 w-4 rounded border-slate-600 bg-slate-800 accent-orange-500"
						/>
						<span class="flex-1 text-sm {task.done ? 'text-slate-500 line-through' : 'text-slate-200'}">
							{task.title}
						</span>
						<button
							type="button"
							onclick={() => removeTask(task.id)}
							class="text-xs text-slate-500 transition hover:text-red-400"
						>
							Remove
						</button>
					</li>
				{:else}
					<li class="py-4 text-center text-sm text-slate-500">No tasks in this view.</li>
				{/each}
			</ul>
		</section>
	</div>
</main>
