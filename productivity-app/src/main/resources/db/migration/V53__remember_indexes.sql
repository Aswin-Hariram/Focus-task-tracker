create index if not exists idx_remember_items_state_updated on remember_items(state, updated_at desc);
create index if not exists idx_remember_items_collection on remember_items(collection);
create index if not exists idx_remember_blocks_item_sort on remember_blocks(item_id, sort_order);
create index if not exists idx_remember_blocks_type on remember_blocks(type);
