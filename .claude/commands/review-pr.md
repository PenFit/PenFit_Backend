---
description: 리뷰어 셋을 동시에 돌려 PR 판정을 낸다
---

`develop` 과 현재 브랜치의 diff 를 리뷰한다.

1. `git diff develop...HEAD` 로 diff 를 뽑고 PR 설명이 있으면 같이 준비한다
2. `review-spec`, `review-correctness`, `review-security` 를 동시에 실행한다. 셋은 서로의 결과를 보지 않는다
3. 세 결과를 그대로 붙이고 맨 위에 최종 판정을 적는다. 최종 판정은 셋 중 가장 높은 등급을 따른다
4. 걸린 시간을 적는다

결과를 요약하거나 지적을 합치지 않는다. 같은 문제를 둘이 짚었으면 그것도 정보다.
