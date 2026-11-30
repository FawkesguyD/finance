package finance.repository;

import finance.model.User;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserRepository {
    void saveUser(User user);

    Optional<User> findUserById(UUID id);

    Optional<User> findByLogin(String login);

    boolean existsByLogin(String login);

    List<User> findAllUsers();
}
