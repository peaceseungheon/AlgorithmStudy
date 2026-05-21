INSERT INTO tag (name, slug, description) VALUES
  ('동적계획법',   'dp',              'Dynamic Programming'),
  ('그래프',       'graph',           'Graph traversal, shortest path'),
  ('문자열',       'string',          'String matching, parsing'),
  ('그리디',       'greedy',          'Greedy algorithms'),
  ('수학',         'math',            'Number theory, combinatorics'),
  ('자료구조',     'data-structure',  'Stack, Queue, Heap, Tree'),
  ('탐색',         'search',          'BFS/DFS, binary search, backtracking')
ON CONFLICT (slug) DO NOTHING;
