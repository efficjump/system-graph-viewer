create table customers (
    id bigint primary key auto_increment,
    name varchar(120) not null,
    email varchar(255) not null unique,
    status varchar(30) not null,
    created_at timestamp not null default current_timestamp
);

create table products (
    id bigint primary key auto_increment,
    sku varchar(80) not null unique,
    name varchar(200) not null,
    price decimal(15, 2) not null
);

create table inventory (
    product_id bigint primary key,
    available_quantity integer not null,
    updated_at timestamp not null default current_timestamp,
    constraint fk_inventory_product
        foreign key (product_id) references products(id)
);

create table orders (
    id bigint primary key auto_increment,
    customer_id bigint not null,
    status varchar(30) not null,
    ordered_at timestamp not null,
    constraint fk_orders_customer
        foreign key (customer_id) references customers(id)
);

create table order_items (
    id bigint primary key auto_increment,
    order_id bigint not null,
    product_id bigint not null,
    quantity integer not null,
    unit_price decimal(15, 2) not null,
    constraint fk_order_items_order
        foreign key (order_id) references orders(id),
    constraint fk_order_items_product
        foreign key (product_id) references products(id)
);

create table payments (
    id bigint primary key auto_increment,
    order_id bigint not null,
    provider varchar(50) not null,
    amount decimal(15, 2) not null,
    status varchar(30) not null,
    approved_at timestamp null,
    constraint fk_payments_order
        foreign key (order_id) references orders(id)
);
