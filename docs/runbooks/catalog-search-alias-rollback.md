# 검색 인덱스 되돌리기

전체 색인이 만든 새 인덱스에 문제가 있을 때 alias `products`를 직전 인덱스로 옮기는 절차다. 전체 색인은 새 인덱스(`products_<UTC 시각>`)를 만든 뒤 alias를 옮기고, 직전 인덱스 하나를 되돌리기용으로 남긴다(`FullIndexer`).

## 1. 인덱스 확인

```bash
curl -s "$ES/_cat/aliases/products?v"           # 지금 alias가 가리키는 인덱스
curl -s "$ES/_cat/indices/products_*?v&s=index" # 남아 있는 인덱스. 만든 시각이 이름에 있다
```

## 2. alias 옮기기

한 번의 요청으로 옮겨야 검색이 끊기지 않는다.

```bash
curl -s -X POST "$ES/_aliases" -H 'Content-Type: application/json' -d '{
  "actions": [
    {"remove": {"index": "<지금 인덱스>", "alias": "products"}},
    {"add":    {"index": "<직전 인덱스>", "alias": "products"}}
  ]
}'
```

## 3. 다시 만들어지지 않게 하기

되돌린 인덱스를 만든 뒤 `catalog.search.full.cron` 시각이 이미 지났으면 다음 확인 때 전체 색인이 다시 돈다. 원인을 고치기 전까지 막으려면 `CATALOG_SEARCH_ENABLED=false`로 색인을 끈다.

- 꺼도 `index_task`는 쌓이므로 다시 켜면 밀린 상품부터 반영된다.
- 되돌린 뒤 전체 색인이 돌면 문제 있던 인덱스는 오래된 인덱스로 지워진다.

## 4. 확인

1. 1번의 alias 조회로 직전 인덱스를 가리키는지 본다.
2. 공개 상품 목록·검색 API가 결과를 돌려주는지 본다.
