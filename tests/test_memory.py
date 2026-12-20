from mila.memory.store import MemoryStore

def test_memory_round_trip(tmp_path):
    store = MemoryStore(str(tmp_path / "test.sqlite3"))
    store.add_message("user", "Привет")
    store.add_message("assistant", "Здравствуйте!")
    assert store.recent_messages() == [
        {"role": "user", "content": "Привет"},
        {"role": "assistant", "content": "Здравствуйте!"},
    ]
