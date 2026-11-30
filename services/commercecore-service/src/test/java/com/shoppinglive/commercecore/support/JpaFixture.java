package com.shoppinglive.commercecore.support;

import jakarta.persistence.*;
import javax.sql.DataSource;
import org.springframework.orm.jpa.*;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;

public final class JpaFixture implements AutoCloseable {
    private final LocalContainerEntityManagerFactoryBean factory =
            new LocalContainerEntityManagerFactoryBean();
    public final EntityManager entities;
    public final JpaTransactionManager manager;

    public JpaFixture(DataSource source, String... packages) {
        factory.setDataSource(source);
        factory.setPackagesToScan(packages);
        var adapter = new HibernateJpaVendorAdapter();
        factory.setJpaVendorAdapter(adapter);
        var properties = new java.util.HashMap<String, Object>();
        properties.put(
                "hibernate.physical_naming_strategy",
                "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy");
        factory.setJpaPropertyMap(properties);
        factory.afterPropertiesSet();
        var emf = factory.getObject();
        manager = new JpaTransactionManager(emf);
        entities = SharedEntityManagerCreator.createSharedEntityManager(emf);
    }

    public void execute(String sql) {
        new org.springframework.transaction.support.TransactionTemplate(manager)
                .executeWithoutResult(tx -> entities.createNativeQuery(sql).executeUpdate());
    }

    @Override
    public void close() {
        factory.destroy();
    }
}
