package checkpoint

import "context"

type memoryStore struct {
	values map[string]string
}

func newMemoryStore() *memoryStore {
	return &memoryStore{values: map[string]string{}}
}

func (s *memoryStore) Get(_ context.Context, key string) (string, error) {
	return s.values[key], nil
}

func (s *memoryStore) Set(_ context.Context, key string, value string) error {
	s.values[key] = value
	return nil
}

func (s *memoryStore) Del(_ context.Context, key string) error {
	delete(s.values, key)
	return nil
}
