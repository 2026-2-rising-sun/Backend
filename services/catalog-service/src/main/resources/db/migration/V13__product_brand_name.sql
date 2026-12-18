-- 상품 카드·상세·장바구니에 보여 줄 브랜드명. 판매자명과 같고 판매자 센터가 채워 보낸 값을 저장만 한다. 모르면 null.
ALTER TABLE product ADD COLUMN brand_name VARCHAR(80);
