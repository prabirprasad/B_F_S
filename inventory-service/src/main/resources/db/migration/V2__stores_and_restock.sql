CREATE TABLE inventory.stores (
    store_id  TEXT             PRIMARY KEY,
    name      TEXT             NOT NULL,
    lat       DOUBLE PRECISION NOT NULL,
    lng       DOUBLE PRECISION NOT NULL
);

INSERT INTO inventory.stores (store_id, name, lat, lng) VALUES
    ('store-1', 'Blinkut Central', 12.9716, 77.5946),
    ('store-2', 'Blinkut East', 12.9352, 77.6245),
    ('store-3', 'Blinkut North', 13.0350, 77.5970);
