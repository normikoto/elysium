-- Domain blocks cover the domain of an actor's verified address too, and their cleanup finds actors by it.
CREATE INDEX actor_address_domain_idx ON actor (lower(split_part(webfinger, '@', 2))) WHERE NOT is_local;
