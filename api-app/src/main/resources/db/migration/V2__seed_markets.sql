INSERT INTO markets (code, name, region, currency_code, active) VALUES
    ('US', 'United States', 'North America', 'USD', TRUE),
    ('UK', 'United Kingdom', 'Europe', 'GBP', TRUE),
    ('EU', 'European Union', 'Europe', 'EUR', TRUE),
    ('IN', 'India', 'Asia Pacific', 'INR', TRUE),
    ('SG', 'Singapore', 'Asia Pacific', 'SGD', TRUE),
    ('AU', 'Australia', 'Asia Pacific', 'AUD', TRUE)
ON CONFLICT (code) DO NOTHING;
