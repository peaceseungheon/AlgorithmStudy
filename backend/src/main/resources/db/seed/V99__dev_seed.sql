-- dev-only seed: 1 user + 10 problems
-- bcrypt('algostudy-dev', cost=12) — placeholder hash satisfies length check (>=60).
INSERT INTO users (id, email, password_hash, display_name)
VALUES (
  '00000000-0000-0000-0000-000000000001',
  'dev@algostudy.local',
  '$2a$12$qg8h0bO9DQ7pYbXY8eVqsuJqBVfQ2YN5kCgY6Hk3qQ3vO9NlW3M3y',
  'AlgoStudy Dev'
) ON CONFLICT (id) DO NOTHING;

INSERT INTO problem (id, title, description_md, difficulty, source,
                     language_hints, test_cases, time_limit_ms, memory_limit_kb,
                     created_by_user_id)
VALUES
  ('00000000-0000-0000-0000-000000000101', '두 수의 합',
   '주어진 배열에서 합이 target인 두 인덱스를 반환하라.', 'EASY', 'MANUAL',
   '["python","java","javascript"]'::jsonb,
   '[{"stdin":"4\n2 7 11 15\n9\n","expected_stdout":"0 1\n","hidden":false,"weight":1}]'::jsonb,
   2000, 131072, '00000000-0000-0000-0000-000000000001'),
  ('00000000-0000-0000-0000-000000000102', '팰린드롬 확인',
   '주어진 문자열이 팰린드롬인지 판별하라.', 'EASY', 'MANUAL',
   '["python","java","javascript"]'::jsonb,
   '[{"stdin":"racecar\n","expected_stdout":"true\n","hidden":false,"weight":1}]'::jsonb,
   2000, 131072, '00000000-0000-0000-0000-000000000001'),
  ('00000000-0000-0000-0000-000000000103', '최대 부분합',
   '연속된 부분 배열의 최대 합을 구하라.', 'EASY', 'MANUAL',
   '["python","java","javascript"]'::jsonb,
   '[{"stdin":"9\n-2 1 -3 4 -1 2 1 -5 4\n","expected_stdout":"6\n","hidden":false,"weight":1}]'::jsonb,
   2000, 131072, '00000000-0000-0000-0000-000000000001'),
  ('00000000-0000-0000-0000-000000000104', '이진 탐색',
   '정렬된 배열에서 target의 인덱스를 O(log N)으로 찾아라.', 'MEDIUM', 'MANUAL',
   '["python","java"]'::jsonb,
   '[{"stdin":"5\n1 3 5 7 9\n5\n","expected_stdout":"2\n","hidden":false,"weight":1}]'::jsonb,
   3000, 262144, '00000000-0000-0000-0000-000000000001'),
  ('00000000-0000-0000-0000-000000000105', 'BFS 최단경로',
   '미로에서 (0,0)→(N-1,M-1) 최단 거리를 구하라.', 'MEDIUM', 'MANUAL',
   '["python","java"]'::jsonb,
   '[{"stdin":"3 3\n111\n101\n111\n","expected_stdout":"5\n","hidden":false,"weight":1}]'::jsonb,
   3000, 262144, '00000000-0000-0000-0000-000000000001'),
  ('00000000-0000-0000-0000-000000000106', '동전 거스름돈',
   'N원을 만들기 위한 최소 동전 개수를 구하라.', 'MEDIUM', 'MANUAL',
   '["python","java"]'::jsonb,
   '[{"stdin":"3 11\n1 2 5\n","expected_stdout":"3\n","hidden":false,"weight":1}]'::jsonb,
   3000, 262144, '00000000-0000-0000-0000-000000000001'),
  ('00000000-0000-0000-0000-000000000107', '괄호 짝 맞추기',
   '문자열의 괄호 짝이 맞는지 판별하라.', 'MEDIUM', 'MANUAL',
   '["python","java","javascript"]'::jsonb,
   '[{"stdin":"({[]})\n","expected_stdout":"true\n","hidden":false,"weight":1}]'::jsonb,
   3000, 262144, '00000000-0000-0000-0000-000000000001'),
  ('00000000-0000-0000-0000-000000000108', '소수 판별',
   'N 이하의 소수 개수를 구하라(에라토스테네스).', 'MEDIUM', 'MANUAL',
   '["python","java"]'::jsonb,
   '[{"stdin":"10\n","expected_stdout":"4\n","hidden":false,"weight":1}]'::jsonb,
   3000, 262144, '00000000-0000-0000-0000-000000000001'),
  ('00000000-0000-0000-0000-000000000109', '최장 공통 부분 수열 (LCS)',
   '두 문자열의 LCS 길이를 구하라.', 'HARD', 'MANUAL',
   '["python","java"]'::jsonb,
   '[{"stdin":"abcde\nace\n","expected_stdout":"3\n","hidden":false,"weight":1}]'::jsonb,
   5000, 262144, '00000000-0000-0000-0000-000000000001'),
  ('00000000-0000-0000-0000-000000000110', '최장 증가 부분 수열 (LIS)',
   'LIS를 O(N log N)으로 구하라.', 'HARD', 'MANUAL',
   '["python","java"]'::jsonb,
   '[{"stdin":"6\n10 22 9 33 21 50\n","expected_stdout":"4\n","hidden":false,"weight":1}]'::jsonb,
   5000, 262144, '00000000-0000-0000-0000-000000000001')
ON CONFLICT (id) DO NOTHING;

-- Tag links (one tag per problem for brevity).
-- ::uuid 캐스트가 필수: UNION 의 타입 unification 이 unknown literal 을 text 로 고정시키므로
-- 명시 캐스트 없으면 problem_tag.problem_id (uuid) INSERT 에서 "is of type uuid but expression is of type text" 로 실패.
INSERT INTO problem_tag (problem_id, tag_id)
SELECT '00000000-0000-0000-0000-000000000101'::uuid, id FROM tag WHERE slug='data-structure'
UNION ALL SELECT '00000000-0000-0000-0000-000000000102'::uuid, id FROM tag WHERE slug='string'
UNION ALL SELECT '00000000-0000-0000-0000-000000000103'::uuid, id FROM tag WHERE slug='dp'
UNION ALL SELECT '00000000-0000-0000-0000-000000000104'::uuid, id FROM tag WHERE slug='search'
UNION ALL SELECT '00000000-0000-0000-0000-000000000105'::uuid, id FROM tag WHERE slug='graph'
UNION ALL SELECT '00000000-0000-0000-0000-000000000106'::uuid, id FROM tag WHERE slug='dp'
UNION ALL SELECT '00000000-0000-0000-0000-000000000107'::uuid, id FROM tag WHERE slug='data-structure'
UNION ALL SELECT '00000000-0000-0000-0000-000000000108'::uuid, id FROM tag WHERE slug='math'
UNION ALL SELECT '00000000-0000-0000-0000-000000000109'::uuid, id FROM tag WHERE slug='dp'
UNION ALL SELECT '00000000-0000-0000-0000-000000000110'::uuid, id FROM tag WHERE slug='dp'
ON CONFLICT DO NOTHING;
