INSERT INTO tasks (title, description, done, priority, created_at, updated_at, version)
VALUES
    ('Try $state and $derived runes', 'Explore reactive primitives in Svelte 5 runes mode.', TRUE, 'MEDIUM', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0),
    ('Style components with Tailwind v4', 'Use @tailwindcss/vite with zero legacy config.', TRUE, 'LOW', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0),
    ('Connect SvelteKit to Quarkus API', 'Wire frontend CRUD calls to the virtual-thread REST backend.', FALSE, 'HIGH', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0);
