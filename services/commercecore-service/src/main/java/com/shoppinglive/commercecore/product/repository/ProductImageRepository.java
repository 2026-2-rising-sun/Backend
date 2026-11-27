package com.shoppinglive.commercecore.product.repository;

import com.shoppinglive.commercecore.product.entity.ProductImage;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ProductImageRepository extends JpaRepository<ProductImage, Long> {

    boolean existsByStorageKey(String key);

    @Query(
            """
            select image from ProductImage image
            where not exists (select 1 from Product p where p.mainImageId = image.id)
            """)
    List<ProductImage> findAllNotReferencedByProduct();
}
